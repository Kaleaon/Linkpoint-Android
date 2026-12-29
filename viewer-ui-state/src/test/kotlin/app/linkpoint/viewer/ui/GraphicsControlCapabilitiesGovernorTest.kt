package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
