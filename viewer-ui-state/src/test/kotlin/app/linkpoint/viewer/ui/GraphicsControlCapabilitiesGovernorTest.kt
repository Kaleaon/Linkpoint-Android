package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SsaoQuality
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
    fun `resolveGraphicsControlCapabilities models VRAM ceilings across constrained, 4GB hardware, and unrestricted tiers`() {
        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(256, constrained.maxAllowedVramBudgetMb)
        assertEquals(256, constrained.effectiveVramBudgetMb(1024))
        assertEquals(128, constrained.effectiveVramBudgetMb(128))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.CONSTRAINED_TIER, constrained.vramBudgetSummaryKey)

        val hardwareCapped4Gb = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            maxAllowedVramBudgetMb = 256,
        )
        assertEquals(256, hardwareCapped4Gb.maxAllowedVramBudgetMb)
        assertEquals(256, hardwareCapped4Gb.effectiveVramBudgetMb(1024))
        assertEquals(192, hardwareCapped4Gb.effectiveVramBudgetMb(192))
        assertEquals(GraphicsCapabilityBadgeKey.HARDWARE_LIMIT, hardwareCapped4Gb.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.HARDWARE_LIMIT, hardwareCapped4Gb.vramBudgetSummaryKey)

        val unrestricted = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            maxAllowedVramBudgetMb = 1024,
        )
        assertEquals(1024, unrestricted.maxAllowedVramBudgetMb)
        assertEquals(1024, unrestricted.effectiveVramBudgetMb(1024))
        assertNull(unrestricted.vramBudgetBadgeKey)
        assertEquals(VramBudgetSummaryKey.UNRESTRICTED, unrestricted.vramBudgetSummaryKey)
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

        // Low unplugged battery surfaces LOW_BATTERY badge on Frame Rate Cap without forcing Battery Saver.
        val lowBatteryOnly = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            lowBatteryActive = true,
        )
        assertTrue(lowBatteryOnly.lowBatteryActive)
        assertFalse(lowBatteryOnly.batterySaverEnabled)
        assertTrue(lowBatteryOnly.glowBloomEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.LOW_BATTERY, lowBatteryOnly.frameRateCapBadgeKey(FrameRateCap.AUTO))
        assertEquals(GraphicsCapabilityBadgeKey.LOW_BATTERY, lowBatteryOnly.frameRateCapBadgeKey(FrameRateCap.FPS_60))
        assertEquals(GraphicsCapabilityBadgeKey.LOW_BATTERY, lowBatteryOnly.frameRateCapBadgeKey(FrameRateCap.FPS_30))

        // Low battery outranks CONSTRAINED_TIER AUTO cap.
        val constrainedLowBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            lowBatteryActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.LOW_BATTERY, constrainedLowBattery.frameRateCapBadgeKey(FrameRateCap.AUTO))
        assertEquals(GraphicsCapabilityBadgeKey.LOW_BATTERY, constrainedLowBattery.frameRateCapBadgeKey(FrameRateCap.FPS_60))

        // Higher-priority thermal, OS Power Saver, Game Mode Battery, and in-app Battery Saver outrank lowBatteryActive.
        val thermalOverLowBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
            osPowerSaveMode = true,
            gameModeBattery = true,
            batterySaverEnabled = true,
            lowBatteryActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalOverLowBattery.frameRateCapBadgeKey(FrameRateCap.AUTO))

        val osSaverOverLowBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            osPowerSaveMode = true,
            gameModeBattery = true,
            batterySaverEnabled = true,
            lowBatteryActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.OS_POWER_SAVER, osSaverOverLowBattery.frameRateCapBadgeKey(FrameRateCap.AUTO))

        val gameModeOverLowBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            gameModeBattery = true,
            batterySaverEnabled = true,
            lowBatteryActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY, gameModeOverLowBattery.frameRateCapBadgeKey(FrameRateCap.AUTO))

        val appSaverOverLowBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
            lowBatteryActive = true,
        )
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, appSaverOverLowBattery.frameRateCapBadgeKey(FrameRateCap.AUTO))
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
    fun `world slider helpers enforce constrained tier caps, governor scales, floors, and CONSTRAINED_TIER badge`() {
        val constrainedFull = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            governorBudgetTier = BudgetTier.FULL,
        )
        val standardFull = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.FULL,
        )
        val highEndFull = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            governorBudgetTier = BudgetTier.FULL,
        )

        // CONSTRAINED caps draw distance at 64m, objects at 350, LOD at 0.75x even at governor FULL.
        assertEquals(64f, constrainedFull.effectiveDrawDistanceMeters(128f, 1.0f), 0.001f)
        assertEquals(64f, constrainedFull.effectiveDrawDistanceMeters(64f, 1.0f), 0.001f)
        assertEquals(48f, constrainedFull.effectiveDrawDistanceMeters(48f, 0.6f), 0.001f)
        assertEquals(64f, constrainedFull.effectiveDrawDistanceMeters(128f, Float.NaN), 0.001f)
        assertEquals(350, constrainedFull.effectiveMaxDrawnObjects(500, 1.0f))
        assertEquals(263, constrainedFull.effectiveMaxDrawnObjects(500, 0.75f))
        assertEquals(175, constrainedFull.effectiveMaxDrawnObjects(500, 0.50f))
        assertEquals(350, constrainedFull.effectiveMaxDrawnObjects(500, Float.NaN))
        assertEquals(0.75f, constrainedFull.effectiveLodFactor(1.5f, 1.0f), 0.001f)
        assertEquals(0.5625f, constrainedFull.effectiveLodFactor(1.5f, 0.75f), 0.001f)
        assertEquals(0.25f, constrainedFull.effectiveLodFactor(0.5f, 0.10f), 0.001f)
        assertEquals(0.75f, constrainedFull.effectiveLodFactor(1.5f, Float.NaN), 0.001f)

        // Badge resolves to CONSTRAINED_TIER when capped below user target at governor FULL.
        assertEquals(
            GraphicsCapabilityBadgeKey.CONSTRAINED_TIER,
            constrainedFull.sliderGovernorBadgeKey(isScaledDown = true),
        )
        assertNull(constrainedFull.sliderGovernorBadgeKey(isScaledDown = false))

        // STANDARD and HIGH_END are uncapped at scale 1.0 and scale cleanly with governor.
        for (cap in listOf(standardFull, highEndFull)) {
            assertEquals(128f, cap.effectiveDrawDistanceMeters(128f, 1.0f), 0.001f)
            assertEquals(102.4f, cap.effectiveDrawDistanceMeters(128f, 0.80f), 0.01f)
            assertEquals(64f, cap.effectiveDrawDistanceMeters(96f, 0.60f), 0.001f)
            assertEquals(500, cap.effectiveMaxDrawnObjects(500, 1.0f))
            assertEquals(375, cap.effectiveMaxDrawnObjects(500, 0.75f))
            assertEquals(150, cap.effectiveMaxDrawnObjects(300, 0.10f))
            assertEquals(1.5f, cap.effectiveLodFactor(1.5f, 1.0f), 0.001f)
            assertEquals(1.125f, cap.effectiveLodFactor(1.5f, 0.75f), 0.001f)
        }
    }

    @Test
    fun `auroraWeather capability gates hard throttling and surfaces constrained drop cap across backends`() {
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
        for (status in listOf(filamentStatus, gles3Status, gles2Status)) {
            val standard = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.STANDARD,
            )
            assertTrue(standard.auroraWeatherEnabled)
            assertNull(standard.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.AVAILABLE, standard.auroraWeatherSummaryKey)
            assertEquals(640, standard.auroraWeatherMaxDrops)

            val constrained = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertTrue(constrained.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrained.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.CONSTRAINED_TIER, constrained.auroraWeatherSummaryKey)
            assertEquals(256, constrained.auroraWeatherMaxDrops)

            val appBatterySaver = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = true,
            )
            assertFalse(appBatterySaver.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, appBatterySaver.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.BATTERY_SAVER, appBatterySaver.auroraWeatherSummaryKey)

            val osPowerSaver = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.STANDARD,
                osPowerSaveMode = true,
            )
            assertFalse(osPowerSaver.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.OS_POWER_SAVER, osPowerSaver.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.OS_POWER_SAVER, osPowerSaver.auroraWeatherSummaryKey)

            val gameModeBattery = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.STANDARD,
                gameModeBattery = true,
            )
            assertFalse(gameModeBattery.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.GAME_MODE_BATTERY, gameModeBattery.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.GAME_MODE_BATTERY, gameModeBattery.auroraWeatherSummaryKey)

            val thermal = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalProtectionActive = true,
            )
            assertFalse(thermal.auroraWeatherEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermal.auroraWeatherBadgeKey)
            assertEquals(AuroraWeatherSummaryKey.THERMAL_THROTTLING, thermal.auroraWeatherSummaryKey)
        }
    }

    @Test
    fun `anti-aliasing gating aligns with OpenGL ES 3_0 and ES 2_0 policy while Volumetric Clouds stays Filament-only`() {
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

        // Filament STANDARD: all AA modes enabled, no badge, AVAILABLE summary.
        val filamentStandard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        for (mode in AntiAliasingMode.entries) {
            assertTrue(filamentStandard.isAntiAliasingModeEnabled(mode))
            assertEquals(mode, filamentStandard.effectiveAntiAliasingMode(mode))
        }
        assertNull(filamentStandard.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.AVAILABLE, filamentStandard.antiAliasingSummaryKey)
        assertNull(filamentStandard.volumetricCloudsBadgeKey)

        // OpenGL ES 3.0+ STANDARD: NONE, FXAA, MSAA_4X enabled; TAA disabled and falls back to FXAA without mutating pref.
        val gles3Standard = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertFalse(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.NONE))
        assertEquals(AntiAliasingMode.FXAA, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.MSAA_4X, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.FXAA, gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertNull(gles3Standard.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GLES, gles3Standard.antiAliasingSummaryKey)
        assertEquals(PhototoolsQualityNoteKey.GLES, gles3Standard.phototoolsQualityNoteKey)
        assertFalse(gles3Standard.volumetricCloudsEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Standard.volumetricCloudsBadgeKey)

        // OpenGL ES 3.0+ CONSTRAINED, Battery Saver, and thermal throttling: only NONE enabled; TAA/FXAA/MSAA fall back to NONE.
        val gles3Constrained = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(gles3Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles3Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles3Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(gles3Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles3Constrained.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.NONE, gles3Constrained.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, gles3Constrained.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, gles3Constrained.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.CONSTRAINED_TIER, gles3Constrained.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Constrained.volumetricCloudsBadgeKey)

        val gles3Battery = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        assertTrue(gles3Battery.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles3Battery.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles3Battery.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(gles3Battery.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles3Battery.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles3Battery.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.BATTERY_SAVER, gles3Battery.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Battery.volumetricCloudsBadgeKey)

        val gles3Thermal = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
        )
        assertTrue(gles3Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles3Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles3Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(gles3Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles3Thermal.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles3Thermal.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, gles3Thermal.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Thermal.volumetricCloudsBadgeKey)

        // OpenGL ES 2.0 STANDARD: NONE and MSAA_4X enabled (matching shouldAllowEs2WindowMsaa); FXAA and TAA disabled -> NONE.
        val gles2Standard = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertTrue(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertTrue(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.NONE))
        assertEquals(AntiAliasingMode.NONE, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.NONE, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.MSAA_4X, gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertNull(gles2Standard.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GLES, gles2Standard.antiAliasingSummaryKey)
        assertEquals(PhototoolsQualityNoteKey.UNSUPPORTED_ES2, gles2Standard.phototoolsQualityNoteKey)
        assertFalse(gles2Standard.volumetricCloudsEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles2Standard.volumetricCloudsBadgeKey)

        // OpenGL ES 2.0 CONSTRAINED, Battery Saver, and thermal throttling: MSAA_4X disabled, NONE stays enabled.
        val gles2Constrained = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(gles2Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Constrained.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles2Constrained.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, gles2Constrained.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.CONSTRAINED_TIER, gles2Constrained.antiAliasingSummaryKey)

        val gles2Battery = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        assertTrue(gles2Battery.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Battery.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, gles2Battery.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.BATTERY_SAVER, gles2Battery.antiAliasingSummaryKey)

        val gles2Thermal = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
        )
        assertTrue(gles2Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Thermal.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, gles2Thermal.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, gles2Thermal.antiAliasingSummaryKey)
    }

    @Test
    fun `governor CONSERVE disables shed visual toggles and emits GOVERNOR_CONSERVE badges and summary keys across backends`() {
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

        // Filament HIGH_END in CONSERVE: all shed toggles disabled with GOVERNOR_CONSERVE badges and summaries.
        val filamentHighConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertFalse(filamentHighConserve.predictivePreloadEnabled)
        assertFalse(filamentHighConserve.effectivePredictivePreloadChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.predictivePreloadBadgeKey)
        assertEquals(PredictivePreloadSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.predictivePreloadSummaryKey(true))

        assertFalse(filamentHighConserve.sunMoonShadowEnabled)
        assertFalse(filamentHighConserve.projectorsShadowEnabled)
        assertEquals(0, filamentHighConserve.effectiveShadowDetail(2))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.sunMoonShadowBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.projectorsShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.sunMoonShadowSummaryKey)
        assertEquals(ProjectorsShadowSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.projectorsShadowSummaryKey)

        assertFalse(filamentHighConserve.optionalPostFxEnabled)
        assertFalse(filamentHighConserve.glowBloomEnabled)
        assertFalse(filamentHighConserve.effectiveGlowBloomChecked(true))
        assertFalse(filamentHighConserve.isBloomStrengthEnabled(true))
        assertFalse(filamentHighConserve.isFilamentBloomOptionsEnabled(true))
        assertFalse(filamentHighConserve.effectiveBloomLensFlareChecked(true, true))
        assertFalse(filamentHighConserve.godRaysEnabled)
        assertFalse(filamentHighConserve.effectiveGodRaysChecked(true))
        assertFalse(filamentHighConserve.skyAuroraEnabled)
        assertFalse(filamentHighConserve.effectiveSkyAuroraChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.optionalPostFxBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.bloomStrengthBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.filamentBloomOptionsBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.godRaysBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.skyAuroraBadgeKey)
        assertEquals(GlowBloomSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.glowBloomSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.bloomStrengthSummaryKey(true))
        assertEquals(OptionalPostFxSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.godRaysSummaryKey)
        assertEquals(OptionalPostFxSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.skyAuroraSummaryKey)
        assertEquals(PhototoolsPostFxNoticeKey.GOVERNOR_CONSERVE, filamentHighConserve.phototoolsPostFxNoticeKey)

        assertFalse(filamentHighConserve.auroraWeatherEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.auroraWeatherSummaryKey)

        assertFalse(filamentHighConserve.heavyPostAndAaEnabled)
        assertTrue(filamentHighConserve.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertTrue(filamentHighConserve.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(filamentHighConserve.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(filamentHighConserve.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.FXAA, filamentHighConserve.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.NONE, filamentHighConserve.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, filamentHighConserve.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.antiAliasingSummaryKey)

        assertFalse(filamentHighConserve.ssaoEnabled)
        assertEquals(SsaoQuality.OFF, filamentHighConserve.effectiveSsaoQuality(SsaoQuality.HIGH))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.ssaoSummaryKey)

        assertFalse(filamentHighConserve.isSsrEnabled(dynamicSkyIbl = true))
        assertFalse(filamentHighConserve.effectiveSsrChecked(rawSsrEnabled = true, dynamicSkyIbl = true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.ssrBadgeKey)
        assertEquals(SsrSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.ssrSummaryKey(true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.GOVERNOR_CONSERVE, filamentHighConserve.phototoolsQualityNoteKey)

        assertFalse(filamentHighConserve.anisotropyEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.anisotropyBadgeKey)
        assertFalse(filamentHighConserve.terrainTriplanarEnabled)
        assertFalse(filamentHighConserve.effectiveTerrainTriplanarChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.terrainTriplanarBadgeKey)
        assertFalse(filamentHighConserve.volumetricCloudsEnabled)
        assertFalse(filamentHighConserve.effectiveVolumetricCloudsChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.volumetricCloudsBadgeKey)
        assertFalse(filamentHighConserve.softShadowPcssEnabled)
        assertFalse(filamentHighConserve.effectiveSoftShadowPcssChecked(true, effectiveShadowDetail = 2))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.softShadowPcssBadgeKey)

        assertFalse(filamentHighConserve.adaptiveExposureEnabled)
        assertFalse(filamentHighConserve.effectiveAdaptiveExposureChecked(true))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentHighConserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.GOVERNOR_CONSERVE, filamentHighConserve.adaptiveExposureSummaryKey(true))

        // Filament STANDARD in CONSERVE: PCSS keeps HIGH_END_TIER badge; other shed controls emit GOVERNOR_CONSERVE.
        val filamentStandardConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(GraphicsCapabilityBadgeKey.HIGH_END_TIER, filamentStandardConserve.softShadowPcssBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentStandardConserve.volumetricCloudsBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, filamentStandardConserve.sunMoonShadowBadgeKey)

        // OpenGL ES 3.x STANDARD in CONSERVE: FXAA, TAA, and MSAA_4X are gated; Filament-only keeps FILAMENT_ONLY.
        val gles3Conserve = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertTrue(gles3Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles3Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
        assertFalse(gles3Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
        assertFalse(gles3Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(AntiAliasingMode.NONE, gles3Conserve.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
        assertEquals(AntiAliasingMode.NONE, gles3Conserve.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
        assertEquals(AntiAliasingMode.NONE, gles3Conserve.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, gles3Conserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GOVERNOR_CONSERVE, gles3Conserve.antiAliasingSummaryKey)
        assertEquals(PhototoolsQualityNoteKey.GOVERNOR_CONSERVE, gles3Conserve.phototoolsQualityNoteKey)
        assertFalse(gles3Conserve.sunMoonShadowEnabled)
        assertFalse(gles3Conserve.adaptiveExposureEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, gles3Conserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.GOVERNOR_CONSERVE, gles3Conserve.adaptiveExposureSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Conserve.volumetricCloudsBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3Conserve.softShadowPcssBadgeKey)

        // OpenGL ES 2.0 STANDARD in CONSERVE: hardware ES 3.0+ limits take precedence over GOVERNOR_CONSERVE,
        // while ES 2.0 MSAA_4X and software-supported toggles gate on CONSERVE.
        val gles2Conserve = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertTrue(gles2Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
        assertFalse(gles2Conserve.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_CONSERVE, gles2Conserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.GOVERNOR_CONSERVE, gles2Conserve.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Conserve.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.UNSUPPORTED_ES2, gles2Conserve.sunMoonShadowSummaryKey)
        assertFalse(gles2Conserve.glowBloomEnabled)
        assertFalse(gles2Conserve.effectiveGlowBloomChecked(true))
        assertFalse(gles2Conserve.isBloomStrengthEnabled(true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Conserve.glowBloomBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Conserve.bloomStrengthBadgeKey)
        assertEquals(GlowBloomSummaryKey.UNSUPPORTED_ES2, gles2Conserve.glowBloomSummaryKey(true))
        assertEquals(BloomStrengthSummaryKey.UNSUPPORTED_ES2, gles2Conserve.bloomStrengthSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.ES_3_0_PLUS, gles2Conserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.UNSUPPORTED_ES2, gles2Conserve.adaptiveExposureSummaryKey(true))
        assertEquals(PhototoolsQualityNoteKey.UNSUPPORTED_ES2, gles2Conserve.phototoolsQualityNoteKey)
    }

    @Test
    fun `governor BALANCED and FULL keep visual toggles active so saved preferences restore after CONSERVE`() {
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        for (tier in listOf(BudgetTier.BALANCED, BudgetTier.FULL)) {
            val filamentCap = resolveGraphicsControlCapabilities(
                status = filamentStatus,
                deviceTier = DeviceTier.HIGH_END,
                governorBudgetTier = tier,
            )
            assertTrue(filamentCap.predictivePreloadEnabled)
            assertTrue(filamentCap.effectivePredictivePreloadChecked(true))
            assertNull(filamentCap.predictivePreloadBadgeKey)
            assertEquals(PredictivePreloadSummaryKey.ENABLED, filamentCap.predictivePreloadSummaryKey(true))

            assertTrue(filamentCap.sunMoonShadowEnabled)
            assertTrue(filamentCap.projectorsShadowEnabled)
            assertEquals(2, filamentCap.effectiveShadowDetail(2))
            assertNull(filamentCap.sunMoonShadowBadgeKey)
            assertNull(filamentCap.projectorsShadowBadgeKey)
            assertEquals(SunMoonShadowSummaryKey.AVAILABLE, filamentCap.sunMoonShadowSummaryKey)
            assertEquals(ProjectorsShadowSummaryKey.AVAILABLE, filamentCap.projectorsShadowSummaryKey)

            assertTrue(filamentCap.optionalPostFxEnabled)
            assertTrue(filamentCap.glowBloomEnabled)
            assertTrue(filamentCap.effectiveGlowBloomChecked(true))
            assertTrue(filamentCap.godRaysEnabled)
            assertTrue(filamentCap.skyAuroraEnabled)
            assertTrue(filamentCap.auroraWeatherEnabled)
            assertNull(filamentCap.optionalPostFxBadgeKey)
            assertNull(filamentCap.auroraWeatherBadgeKey)
            assertNull(filamentCap.phototoolsPostFxNoticeKey)
            assertEquals(GlowBloomSummaryKey.ENABLED, filamentCap.glowBloomSummaryKey(true))
            assertEquals(BloomStrengthSummaryKey.ENABLED, filamentCap.bloomStrengthSummaryKey(true))
            assertEquals(OptionalPostFxSummaryKey.AVAILABLE, filamentCap.godRaysSummaryKey)
            assertEquals(OptionalPostFxSummaryKey.AVAILABLE, filamentCap.skyAuroraSummaryKey)
            assertEquals(AuroraWeatherSummaryKey.AVAILABLE, filamentCap.auroraWeatherSummaryKey)

            assertTrue(filamentCap.heavyPostAndAaEnabled)
            assertTrue(filamentCap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
            assertTrue(filamentCap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingMode.TAA, filamentCap.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
            assertTrue(filamentCap.ssaoEnabled)
            assertEquals(SsaoQuality.HIGH, filamentCap.effectiveSsaoQuality(SsaoQuality.HIGH))
            assertTrue(filamentCap.isSsrEnabled(dynamicSkyIbl = true))
            assertTrue(filamentCap.effectiveSsrChecked(true, dynamicSkyIbl = true))
            assertNull(filamentCap.antiAliasingBadgeKey)
            assertNull(filamentCap.ssaoBadgeKey)
            assertNull(filamentCap.ssrBadgeKey)
            assertNull(filamentCap.phototoolsQualityNoteKey)
            assertEquals(AntiAliasingSummaryKey.AVAILABLE, filamentCap.antiAliasingSummaryKey)
            assertEquals(SsaoSummaryKey.AVAILABLE, filamentCap.ssaoSummaryKey)
            assertEquals(SsrSummaryKey.ENABLED, filamentCap.ssrSummaryKey(true, dynamicSkyIbl = true))

            assertTrue(filamentCap.anisotropyEnabled)
            assertTrue(filamentCap.terrainTriplanarEnabled)
            assertTrue(filamentCap.volumetricCloudsEnabled)
            assertTrue(filamentCap.softShadowPcssEnabled)
            assertTrue(filamentCap.adaptiveExposureEnabled)
            assertTrue(filamentCap.effectiveAdaptiveExposureChecked(true))
            assertNull(filamentCap.anisotropyBadgeKey)
            assertNull(filamentCap.terrainTriplanarBadgeKey)
            assertNull(filamentCap.volumetricCloudsBadgeKey)
            assertNull(filamentCap.softShadowPcssBadgeKey)
            assertNull(filamentCap.adaptiveExposureBadgeKey)
            assertEquals(AdaptiveExposureSummaryKey.ENABLED, filamentCap.adaptiveExposureSummaryKey(true))

            val gles3Cap = resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = DeviceTier.STANDARD,
                governorBudgetTier = tier,
            )
            assertTrue(gles3Cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertTrue(gles3Cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingSummaryKey.GLES, gles3Cap.antiAliasingSummaryKey)
            assertEquals(PhototoolsQualityNoteKey.GLES, gles3Cap.phototoolsQualityNoteKey)
            assertTrue(gles3Cap.adaptiveExposureEnabled)
        }
    }

    @Test
    fun `battery saver, thermal throttling, and constrained tier outrank GOVERNOR_CONSERVE`() {
        val batteryAndConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = true,
            thermalProtectionActive = true,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndConserve.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.BATTERY_SAVER, batteryAndConserve.sunMoonShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndConserve.optionalPostFxBadgeKey)
        assertEquals(PhototoolsPostFxNoticeKey.BATTERY_SAVER, batteryAndConserve.phototoolsPostFxNoticeKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndConserve.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.BATTERY_SAVER, batteryAndConserve.auroraWeatherSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndConserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.BATTERY_SAVER, batteryAndConserve.antiAliasingSummaryKey)
        assertEquals(PhototoolsQualityNoteKey.BATTERY_SAVER, batteryAndConserve.phototoolsQualityNoteKey)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAndConserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.BATTERY_SAVER, batteryAndConserve.adaptiveExposureSummaryKey(true))

        val thermalAndConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            thermalProtectionActive = true,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalAndConserve.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.THERMAL_THROTTLING, thermalAndConserve.sunMoonShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalAndConserve.optionalPostFxBadgeKey)
        assertEquals(PhototoolsPostFxNoticeKey.THERMAL_THROTTLING, thermalAndConserve.phototoolsPostFxNoticeKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalAndConserve.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.THERMAL_THROTTLING, thermalAndConserve.auroraWeatherSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalAndConserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.THERMAL_THROTTLING, thermalAndConserve.antiAliasingSummaryKey)
        assertEquals(PhototoolsQualityNoteKey.THERMAL_THROTTLING, thermalAndConserve.phototoolsQualityNoteKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalAndConserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.THERMAL_THROTTLING, thermalAndConserve.adaptiveExposureSummaryKey(true))

        val constrainedAndConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertFalse(constrainedAndConserve.sunMoonShadowEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.sunMoonShadowBadgeKey)
        assertEquals(SunMoonShadowSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.sunMoonShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.projectorsShadowBadgeKey)
        assertEquals(ProjectorsShadowSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.projectorsShadowSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.predictivePreloadBadgeKey)
        assertEquals(PredictivePreloadSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.predictivePreloadSummaryKey(true))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.optionalPostFxBadgeKey)
        assertEquals(PhototoolsPostFxNoticeKey.CONSTRAINED_TIER, constrainedAndConserve.phototoolsPostFxNoticeKey)
        assertFalse(constrainedAndConserve.auroraWeatherEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.auroraWeatherBadgeKey)
        assertEquals(AuroraWeatherSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.auroraWeatherSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.antiAliasingBadgeKey)
        assertEquals(AntiAliasingSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.antiAliasingSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.ssaoBadgeKey)
        assertEquals(SsaoSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.ssaoSummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.ssrBadgeKey)
        assertEquals(SsrSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.ssrSummaryKey(true, dynamicSkyIbl = true))
        assertEquals(PhototoolsQualityNoteKey.CONSTRAINED_TIER, constrainedAndConserve.phototoolsQualityNoteKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.anisotropyBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.terrainTriplanarBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.volumetricCloudsBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.softShadowPcssBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedAndConserve.adaptiveExposureBadgeKey)
        assertEquals(AdaptiveExposureSummaryKey.CONSTRAINED_TIER, constrainedAndConserve.adaptiveExposureSummaryKey(true))
    }

    @Test
    fun `OpenGL ES 3_0 depth post-FX falls back MSAA_4X to FXAA without overriding higher-priority gates or Filament and ES 2_0`() {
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

        val gles3Standard = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(
            gles3Standard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = false,
                dynamicSkyIbl = true,
                dofEnabled = false,
            ),
        )
        // SSR without dynamicSkyIbl is ineffective and must not trigger fallback.
        assertFalse(
            gles3Standard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = true,
                dynamicSkyIbl = false,
                dofEnabled = false,
            ),
        )
        // Each depth post-FX consumer (SSAO, SSR with IBL, DoF) triggers fallback on ES 3.0.
        for (ssao in listOf(SsaoQuality.LOW, SsaoQuality.MEDIUM, SsaoQuality.HIGH)) {
            assertTrue(
                gles3Standard.isGles3DepthPostFxActive(
                    ssaoQuality = ssao,
                    ssrEnabled = false,
                    dynamicSkyIbl = false,
                    dofEnabled = false,
                ),
            )
        }
        assertTrue(
            gles3Standard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                dofEnabled = false,
            ),
        )
        assertTrue(
            gles3Standard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.OFF,
                ssrEnabled = false,
                dynamicSkyIbl = false,
                dofEnabled = true,
            ),
        )

        // With depth post-FX active on ES 3.0: MSAA_4X is disabled and resolves to FXAA; summary discloses fallback.
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE, depthPostFxActive = true))
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA, depthPostFxActive = true))
        assertFalse(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, depthPostFxActive = true))
        assertFalse(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA, depthPostFxActive = true))
        assertEquals(
            AntiAliasingMode.FXAA,
            gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingMode.FXAA,
            gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingMode.FXAA,
            gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingMode.NONE,
            gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.NONE, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingSummaryKey.GLES3_DEPTH_POSTFX_FALLBACK,
            gles3Standard.antiAliasingSummaryKey(depthPostFxActive = true),
        )

        // Clearing depth post-FX restores MSAA_4X and standard GLES summary without mutating preference.
        assertTrue(gles3Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, depthPostFxActive = false))
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            gles3Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = false),
        )
        assertEquals(
            AntiAliasingSummaryKey.GLES,
            gles3Standard.antiAliasingSummaryKey(depthPostFxActive = false),
        )

        // Higher-priority gates outrank GLES3_DEPTH_POSTFX_FALLBACK and disable depth post-FX.
        val gatedCases = listOf(
            resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = true,
            ) to AntiAliasingSummaryKey.BATTERY_SAVER,
            resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = DeviceTier.STANDARD,
                thermalProtectionActive = true,
            ) to AntiAliasingSummaryKey.THERMAL_THROTTLING,
            resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = DeviceTier.CONSTRAINED,
            ) to AntiAliasingSummaryKey.CONSTRAINED_TIER,
            resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = DeviceTier.STANDARD,
                governorBudgetTier = BudgetTier.CONSERVE,
            ) to AntiAliasingSummaryKey.GOVERNOR_CONSERVE,
        )
        for ((gatedCap, expectedSummary) in gatedCases) {
            assertFalse(
                gatedCap.isGles3DepthPostFxActive(
                    ssaoQuality = SsaoQuality.HIGH,
                    ssrEnabled = true,
                    dynamicSkyIbl = true,
                    dofEnabled = true,
                ),
            )
            assertEquals(expectedSummary, gatedCap.antiAliasingSummaryKey(depthPostFxActive = true))
            assertEquals(
                AntiAliasingMode.NONE,
                gatedCap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
            )
        }

        // Filament regression check: MSAA_4X stays active with SSAO, SSR, and DoF.
        val filamentStandard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(
            filamentStandard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                dofEnabled = true,
            ),
        )
        assertTrue(filamentStandard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, depthPostFxActive = true))
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            filamentStandard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingSummaryKey.AVAILABLE,
            filamentStandard.antiAliasingSummaryKey(depthPostFxActive = true),
        )

        // OpenGL ES 2.0 regression check: window MSAA_4X stays unaffected and never emits ES 3.0 fallback.
        val gles2Standard = resolveGraphicsControlCapabilities(
            status = gles2Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(
            gles2Standard.isGles3DepthPostFxActive(
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                dofEnabled = true,
            ),
        )
        assertTrue(gles2Standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, depthPostFxActive = true))
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            gles2Standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, depthPostFxActive = true),
        )
        assertEquals(
            AntiAliasingSummaryKey.GLES,
            gles2Standard.antiAliasingSummaryKey(depthPostFxActive = true),
        )
    }

    @Test
    fun `Filament spatial upscaling suppresses FXAA reporting without affecting MSAA_4X, TAA, CONSTRAINED, or GLES`() {
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )

        val standard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(standard.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = false))
        assertTrue(standard.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))

        // When dynamic resolution activates spatial upscaling on Filament STANDARD, FXAA is suppressed.
        assertFalse(standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA, spatialUpscalingActive = true))
        assertEquals(
            AntiAliasingMode.NONE,
            standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA, spatialUpscalingActive = true),
        )
        assertTrue(standard.isAntiAliasingModeEnabled(AntiAliasingMode.NONE, spatialUpscalingActive = true))
        assertTrue(standard.isAntiAliasingModeEnabled(AntiAliasingMode.TAA, spatialUpscalingActive = true))
        assertTrue(standard.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X, spatialUpscalingActive = true))
        assertEquals(
            AntiAliasingMode.TAA,
            standard.effectiveAntiAliasingMode(AntiAliasingMode.TAA, spatialUpscalingActive = true),
        )
        assertEquals(
            AntiAliasingMode.MSAA_4X,
            standard.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X, spatialUpscalingActive = true),
        )

        // When spatial upscaling is inactive, FXAA remains enabled and effective.
        assertTrue(standard.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA, spatialUpscalingActive = false))
        assertEquals(
            AntiAliasingMode.FXAA,
            standard.effectiveAntiAliasingMode(AntiAliasingMode.FXAA, spatialUpscalingActive = false),
        )

        // BALANCED governor forces spatial upscaling active even when dynamic resolution pref is off.
        val standardBalanced = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        assertTrue(standardBalanced.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = false))
        assertEquals(
            AntiAliasingMode.NONE,
            standardBalanced.effectiveAntiAliasingMode(
                AntiAliasingMode.FXAA,
                spatialUpscalingActive = standardBalanced.isFilamentSpatialUpscalingActive(false),
            ),
        )

        // CONSERVE, Battery Saver, Thermal Protection, and CONSTRAINED disable spatial upscaling (bilinear LOW).
        val standardConserve = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertFalse(standardConserve.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))

        val standardBattery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        assertFalse(standardBattery.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))

        val standardThermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            thermalProtectionActive = true,
        )
        assertFalse(standardThermal.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))

        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse(constrained.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))
        assertTrue(
            constrained.isAntiAliasingModeEnabled(
                AntiAliasingMode.FXAA,
                spatialUpscalingActive = constrained.isFilamentSpatialUpscalingActive(true),
            ),
        )

        // OpenGL ES does not run Filament spatial upscaling and keeps FXAA available.
        val gles3 = resolveGraphicsControlCapabilities(
            status = gles3Status,
            deviceTier = DeviceTier.STANDARD,
        )
        assertFalse(gles3.isFilamentSpatialUpscalingActive(dynamicResolutionEnabled = true))
        assertTrue(gles3.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA, spatialUpscalingActive = true))
        assertEquals(
            AntiAliasingMode.FXAA,
            gles3.effectiveAntiAliasingMode(AntiAliasingMode.FXAA, spatialUpscalingActive = true),
        )
    }
}
