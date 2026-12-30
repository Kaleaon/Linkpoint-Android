package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicsControlCapabilitiesGovernorTest {

    private val filamentStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.FILAMENT,
        activeBackend = RenderEngineBackend.FILAMENT,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    private fun worldStatsWithTier(budgetTier: String): WorldStats = WorldStats(
        thermalGovernor = ThermalGovernorTelemetry(
            budgetTier = budgetTier,
            emaFrameTimeMs = 16.0f,
            targetFrameTimeMs = 16.67f,
            thermalPressure = "NONE",
            thermalHeadroom = null,
            thermalHeadroomTier = "NORMAL",
            effectiveBatterySaver = false,
            androidGameMode = "STANDARD",
            preferPowerEfficiency = false,
            gpuOverloaded = false,
        ),
    )

    @Test
    fun `resolveActiveGovernorBudgetTier parses WorldStats thermalGovernor tokens safely`() {
        assertNull(resolveActiveGovernorBudgetTier(WorldStats(thermalGovernor = null)))
        assertNull(resolveActiveGovernorBudgetTier(worldStatsWithTier("")))
        assertNull(resolveActiveGovernorBudgetTier(worldStatsWithTier("unknown")))
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.FULL,
            resolveActiveGovernorBudgetTier(worldStatsWithTier("FULL")),
        )
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.BALANCED,
            resolveActiveGovernorBudgetTier(worldStatsWithTier("balanced")),
        )
        assertEquals(
            AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            resolveActiveGovernorBudgetTier(worldStatsWithTier(" CONSERVE ")),
        )
    }

    @Test
    fun `resolveGraphicsControlCapabilities resolves governor badges and power-thermal precedence`() {
        val fullCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullCap.governorBudgetTier)
        assertNull(fullCap.governorBadgeKey)
        assertNull(fullCap.sliderGovernorBadgeKey(isScaledDown = true))

        val balancedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.sliderGovernorBadgeKey(isScaledDown = true))
        assertNull(balancedCap.sliderGovernorBadgeKey(isScaledDown = false))

        val conserveCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.sliderGovernorBadgeKey(isScaledDown = true))

        val thermalCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, thermalCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.sliderGovernorBadgeKey(isScaledDown = true))

        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, batteryCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryCap.sliderGovernorBadgeKey(isScaledDown = true))
    }

    @Test
    fun `resolveGraphicsControlCapabilities models texture ceilings across constrained, hardware, and standard tiers`() {
        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(256, constrained.maxAllowedTextureDimension)
        assertTrue(constrained.isTextureDimensionEnabled(128))
        assertTrue(constrained.isTextureDimensionEnabled(256))
        assertFalse(constrained.isTextureDimensionEnabled(512))
        assertFalse(constrained.isTextureDimensionEnabled(1024))
        assertEquals(256, constrained.effectiveMaxTextureDimension(1024))
        assertEquals(128, constrained.effectiveMaxTextureDimension(128))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.textureResolutionBadgeKey)
        assertEquals(TextureResolutionSummaryKey.CONSTRAINED_TIER, constrained.textureResolutionSummaryKey)

        val hardwareCapped = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            maxAllowedTextureDimension = 512,
        )
        assertEquals(512, hardwareCapped.maxAllowedTextureDimension)
        assertTrue(hardwareCapped.isTextureDimensionEnabled(512))
        assertFalse(hardwareCapped.isTextureDimensionEnabled(1024))
        assertEquals(512, hardwareCapped.effectiveMaxTextureDimension(1024))
        assertEquals(GraphicsCapabilityBadgeKey.HARDWARE_LIMIT, hardwareCapped.textureResolutionBadgeKey)
        assertEquals(TextureResolutionSummaryKey.HARDWARE_LIMIT, hardwareCapped.textureResolutionSummaryKey)

        val standard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(1024, standard.maxAllowedTextureDimension)
        assertTrue(standard.isTextureDimensionEnabled(1024))
        assertNull(standard.textureResolutionBadgeKey)
        assertEquals(TextureResolutionSummaryKey.UNRESTRICTED, standard.textureResolutionSummaryKey)
    }

    @Test
    fun `constrained tier ARC cap falls back to CONSTRAINED_TIER badge even at governor FULL`() {
        val constrainedFull = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        val effectiveArc = constrainedFull.effectiveMaxAvatarComplexity(rawMaxAvatarComplexity = 120_000)
        assertEquals(35_000, effectiveArc)
        assertTrue(constrainedFull.isMaxAvatarComplexityCapped(120_000, effectiveArc))
        assertEquals(
            GraphicsCapabilityBadgeKey.CONSTRAINED_TIER,
            constrainedFull.sliderGovernorBadgeKey(isScaledDown = true),
        )
        assertNull(constrainedFull.sliderGovernorBadgeKey(isScaledDown = false))

        val uncappedArc = constrainedFull.effectiveMaxAvatarComplexity(rawMaxAvatarComplexity = 30_000)
        assertEquals(30_000, uncappedArc)
        assertFalse(constrainedFull.isMaxAvatarComplexityCapped(30_000, uncappedArc))

        val constrainedThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            thermalProtectionActive = true,
            governorBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(
            GraphicsCapabilityBadgeKey.THERMAL_THROTTLING,
            constrainedThermal.sliderGovernorBadgeKey(isScaledDown = true),
        )
    }

    @Test
    fun `system-enforced Battery Saver and frame rate cap badges resolve deterministically`() {
        val osSaver = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            osPowerSaveMode = true,
        )
        assertTrue(osSaver.batterySaverEnabled)
        assertTrue(osSaver.batterySaverEnforcedBySystem)
        assertFalse(osSaver.isBatterySaverControlEnabled)
        assertTrue(osSaver.effectiveBatterySaverChecked(rawEnabled = false))
        assertEquals(GraphicsCapabilityBadgeKey.OS_POWER_SAVER, osSaver.batterySaverBadgeKey)
        assertEquals(BatterySaverSummaryKey.OS_POWER_SAVER, osSaver.batterySaverSummaryKey(rawEnabled = false))
        assertEquals(GraphicsCapabilityBadgeKey.OS_POWER_SAVER, osSaver.frameRateCapBadgeKey(FrameRateCap.AUTO))
        assertFalse(osSaver.glowBloomEnabled)

        val gameModeBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            gameModeBattery = true,
        )
        assertTrue(gameModeBattery.batterySaverEnabled)
        assertTrue(gameModeBattery.batterySaverEnforcedBySystem)
        assertFalse(gameModeBattery.isBatterySaverControlEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY, gameModeBattery.batterySaverBadgeKey)
        assertEquals(BatterySaverSummaryKey.GAME_MODE_BATTERY, gameModeBattery.batterySaverSummaryKey(rawEnabled = false))
        assertEquals(GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY, gameModeBattery.frameRateCapBadgeKey(FrameRateCap.FPS_60))

        val thermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
            osPowerSaveMode = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.frameRateCapBadgeKey(FrameRateCap.AUTO))

        val constrainedAuto = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAuto.frameRateCapBadgeKey(FrameRateCap.AUTO))
        assertNull(constrainedAuto.frameRateCapBadgeKey(FrameRateCap.FPS_30))
        assertTrue(constrainedAuto.isBatterySaverControlEnabled)
        assertNull(constrainedAuto.batterySaverBadgeKey)
        assertEquals(BatterySaverSummaryKey.OFF, constrainedAuto.batterySaverSummaryKey(rawEnabled = false))
    }
}
