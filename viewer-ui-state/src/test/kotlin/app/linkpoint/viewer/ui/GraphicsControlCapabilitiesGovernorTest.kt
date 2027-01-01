package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.world.AntiAliasingMode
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
    fun `antiAliasingGating aligns with OpenGL ES 3 and ES 2 policies while keeping Volumetric Clouds Filament-only`() {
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

        // OpenGL ES 3.0+ STANDARD/HIGH_END: NONE, FXAA, MSAA_4X enabled; TAA disabled and mapped to FXAA.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val gles3 = resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = tier,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            )
            assertTrue(gles3.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
            assertTrue(gles3.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertFalse(gles3.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
            assertTrue(gles3.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingMode.NONE, gles3.effectiveAntiAliasingMode(AntiAliasingMode.NONE))
            assertEquals(AntiAliasingMode.FXAA, gles3.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
            assertEquals(AntiAliasingMode.FXAA, gles3.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
            assertEquals(AntiAliasingMode.MSAA_4X, gles3.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
            assertNull(gles3.antiAliasingBadgeKey)
            assertEquals(AntiAliasingSummaryKey.GLES, gles3.antiAliasingSummaryKey)
            assertEquals(PhototoolsQualityNoteKey.GLES, gles3.phototoolsQualityNoteKey)
            assertFalse(gles3.volumetricCloudsEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles3.volumetricCloudsBadgeKey)
        }

        // OpenGL ES 3.0+ CONSTRAINED, Battery Saver, and Thermal Throttling: only NONE enabled; TAA falls back to NONE.
        val gles3GatedCases = listOf(
            Triple(DeviceTier.CONSTRAINED, false, false) to Pair(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, AntiAliasingSummaryKey.CONSTRAINED_TIER),
            Triple(DeviceTier.STANDARD, true, false) to Pair(GraphicsCapabilityBadgeKey.BATTERY_SAVER, AntiAliasingSummaryKey.BATTERY_SAVER),
            Triple(DeviceTier.STANDARD, false, true) to Pair(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, AntiAliasingSummaryKey.THERMAL_THROTTLING),
        )
        for ((inputs, expectedKeys) in gles3GatedCases) {
            val (tier, battery, thermal) = inputs
            val (expectedBadge, expectedSummary) = expectedKeys
            val cap = resolveGraphicsControlCapabilities(
                status = gles3Status,
                deviceTier = tier,
                batterySaverEnabled = battery,
                thermalProtectionActive = thermal,
            )
            assertTrue(cap.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
            assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
            assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
            assertEquals(expectedBadge, cap.antiAliasingBadgeKey)
            assertEquals(expectedSummary, cap.antiAliasingSummaryKey)
            assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, cap.volumetricCloudsBadgeKey)
        }

        // OpenGL ES 2.0 STANDARD/HIGH_END: NONE and MSAA_4X enabled; FXAA and TAA disabled and mapped to NONE.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val gles2 = resolveGraphicsControlCapabilities(
                status = gles2Status,
                deviceTier = tier,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            )
            assertTrue(gles2.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
            assertFalse(gles2.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertFalse(gles2.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
            assertTrue(gles2.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingMode.NONE, gles2.effectiveAntiAliasingMode(AntiAliasingMode.NONE))
            assertEquals(AntiAliasingMode.NONE, gles2.effectiveAntiAliasingMode(AntiAliasingMode.FXAA))
            assertEquals(AntiAliasingMode.NONE, gles2.effectiveAntiAliasingMode(AntiAliasingMode.TAA))
            assertEquals(AntiAliasingMode.MSAA_4X, gles2.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
            assertNull(gles2.antiAliasingBadgeKey)
            assertEquals(AntiAliasingSummaryKey.GLES, gles2.antiAliasingSummaryKey)
            assertEquals(PhototoolsQualityNoteKey.UNSUPPORTED_ES2, gles2.phototoolsQualityNoteKey)
            assertFalse(gles2.volumetricCloudsEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, gles2.volumetricCloudsBadgeKey)
        }

        // OpenGL ES 2.0 CONSTRAINED, Battery Saver, and Thermal Throttling: only NONE enabled.
        val gles2GatedCases = listOf(
            Triple(DeviceTier.CONSTRAINED, false, false) to Pair(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, AntiAliasingSummaryKey.CONSTRAINED_TIER),
            Triple(DeviceTier.STANDARD, true, false) to Pair(GraphicsCapabilityBadgeKey.BATTERY_SAVER, AntiAliasingSummaryKey.BATTERY_SAVER),
            Triple(DeviceTier.STANDARD, false, true) to Pair(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, AntiAliasingSummaryKey.THERMAL_THROTTLING),
        )
        for ((inputs, expectedKeys) in gles2GatedCases) {
            val (tier, battery, thermal) = inputs
            val (expectedBadge, expectedSummary) = expectedKeys
            val cap = resolveGraphicsControlCapabilities(
                status = gles2Status,
                deviceTier = tier,
                batterySaverEnabled = battery,
                thermalProtectionActive = thermal,
            )
            assertTrue(cap.isAntiAliasingModeEnabled(AntiAliasingMode.NONE))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.TAA))
            assertFalse(cap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertEquals(AntiAliasingMode.NONE, cap.effectiveAntiAliasingMode(AntiAliasingMode.MSAA_4X))
            assertEquals(expectedBadge, cap.antiAliasingBadgeKey)
            assertEquals(expectedSummary, cap.antiAliasingSummaryKey)
            assertEquals(GraphicsCapabilityBadgeKey.FILAMENT_ONLY, cap.volumetricCloudsBadgeKey)
        }

        // Filament remains unchanged: all modes on STANDARD, NONE + FXAA on CONSTRAINED/Battery/Thermal.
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
}
