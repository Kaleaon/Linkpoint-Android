package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.BudgetTier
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
            BudgetTier.FULL,
            resolveActiveGovernorBudgetTier(worldStatsWithTier("FULL")),
        )
        assertEquals(
            BudgetTier.BALANCED,
            resolveActiveGovernorBudgetTier(worldStatsWithTier("balanced")),
        )
        assertEquals(
            BudgetTier.CONSERVE,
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
            governorBudgetTier = BudgetTier.FULL,
        )
        assertEquals(BudgetTier.FULL, fullCap.governorBudgetTier)
        assertNull(fullCap.governorBadgeKey)
        assertNull(fullCap.sliderGovernorBadgeKey(isScaledDown = true))

        val balancedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        assertEquals(BudgetTier.BALANCED, balancedCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedCap.sliderGovernorBadgeKey(isScaledDown = true))
        assertNull(balancedCap.sliderGovernorBadgeKey(isScaledDown = false))

        val conserveCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = false,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(BudgetTier.CONSERVE, conserveCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, conserveCap.sliderGovernorBadgeKey(isScaledDown = true))

        val thermalCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
            governorBudgetTier = BudgetTier.FULL,
        )
        assertEquals(BudgetTier.CONSERVE, thermalCap.governorBudgetTier)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.governorBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalCap.sliderGovernorBadgeKey(isScaledDown = true))

        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = BudgetTier.FULL,
        )
        assertEquals(BudgetTier.CONSERVE, batteryCap.governorBudgetTier)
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
            governorBudgetTier = BudgetTier.FULL,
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
            governorBudgetTier = BudgetTier.FULL,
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

    @Test
    fun `auroraWeather capability gates on hard throttle and reports constrained cap while remaining interactive`() {
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )

        // Normal STANDARD and HIGH_END across Filament, GLES 3, and GLES 2 keep weather enabled with no badge.
        for (status in listOf(filamentStatus, gles3Status, gles2Status)) {
            for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
                val cap = resolveGraphicsControlCapabilities(
                    status = status,
                    deviceTier = tier,
                )
                assertTrue(cap.auroraWeatherEnabled)
                assertNull(cap.auroraWeatherBadgeKey)
                assertEquals(AuroraWeatherSummaryKey.AVAILABLE, cap.auroraWeatherSummaryKey)
            }
        }

        // Constrained tier without hard throttle keeps weather interactive and reports CONSTRAINED_TIER badge & summary.
        for (status in listOf(filamentStatus, gles3Status, gles2Status)) {
            val constrained = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertTrue(constrained.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.CONSTRAINED_TIER, constrained.auroraWeatherSummaryKey)
        }

        // In-app Battery Saver disables weather on both Filament and GLES.
        for (status in listOf(filamentStatus, gles3Status)) {
            val batterySaver = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = true,
            )
            assertFalse(batterySaver.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batterySaver.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.BATTERY_SAVER, batterySaver.auroraWeatherSummaryKey)
        }

        // OS Power Save disables weather with OS_POWER_SAVER badge & summary.
        val osPowerSave = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            osPowerSaveMode = true,
        )
        assertFalse(osPowerSave.auroraWeatherEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.OS_POWER_SAVER, osPowerSave.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.OS_POWER_SAVER, osPowerSave.auroraWeatherSummaryKey)

        // Game Mode Battery disables weather with GAME_MODE_BATTERY badge & summary.
        val gameModeBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            gameModeBattery = true,
        )
        assertFalse(gameModeBattery.auroraWeatherEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY, gameModeBattery.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.GAME_MODE_BATTERY, gameModeBattery.auroraWeatherSummaryKey)

        // Thermal throttling disables weather with THERMAL_THROTTLING badge & summary even on CONSTRAINED tier.
        val thermal = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
            thermalProtectionActive = true,
        )
        assertFalse(thermal.auroraWeatherEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.THERMAL_THROTTLING, thermal.auroraWeatherSummaryKey)
    }
}
