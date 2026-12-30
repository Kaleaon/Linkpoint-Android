package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `adaptiveExposureEnabled matches shared core policy across all power thermal tier and backend combinations`() {
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
        )
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        val backends = listOf(filamentStatus, gles3Status, gles2Status)
        for (status in backends) {
            val es3Supported = !(status.activeBackend == RenderEngineBackend.OPENGL_ES && status.detectedGlesMajor < 3)
            for (tier in DeviceTier.entries) {
                val tierPolicy = RenderTierPolicy.forTier(tier)
                for (batterySaver in listOf(false, true)) {
                    for (thermalProtection in listOf(false, true)) {
                        val cap = resolveGraphicsControlCapabilities(
                            status = status,
                            deviceTier = tier,
                            batterySaverEnabled = batterySaver,
                            thermalProtectionActive = thermalProtection,
                        )
                        val expected = FilamentRenderPolicy.resolveAdaptiveExposureEnabled(
                            requestedEnabled = true,
                            es3Supported = es3Supported,
                            batterySaverEnabled = batterySaver,
                            thermalThrottling = thermalProtection,
                            capOptionalPostFx = tierPolicy.capOptionalPostFx,
                            allowOptionalPostFx = true,
                        )
                        assertEquals(
                            "Mismatch for backend=${status.activeBackend} es=${status.detectedGlesMajor} tier=$tier battery=$batterySaver thermal=$thermalProtection",
                            expected,
                            cap.adaptiveExposureEnabled,
                        )
                        assertEquals(expected, cap.effectiveAdaptiveExposureChecked(rawEnabled = true))
                        assertFalse(cap.effectiveAdaptiveExposureChecked(rawEnabled = false))
                    }
                }
            }
        }

        // Verify badge and summary precedence remain intact.
        val es2Cap = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, es2Cap.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.UNSUPPORTED_ES2, es2Cap.adaptiveExposureSummaryKey(rawEnabled = true))

        val constrainedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
        )
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedCap.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.CONSTRAINED_TIER, constrainedCap.adaptiveExposureSummaryKey(rawEnabled = true))
    }
}
