package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.ThermalPressure
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Exhaustive parity test verifying [GraphicsControlCapabilities.resolveLocalLightsControlState]
 * matches [SharedEffectsBudgetResolver.resolve] across all combinations of backend, device tier,
 * governor tier, Battery Saver, thermal throttling, effects tier, and user light targets.
 */
class EffectsLightsBudgetParityTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun uiLocalLightsCeilingsMatchSharedEffectsBudgetResolverAcrossAllCombinations() {
        val backends = listOf(
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
            RenderBackendStatus(
                requestedBackend = RenderEngineBackend.OPENGL_ES,
                activeBackend = RenderEngineBackend.OPENGL_ES,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
            ),
        )
        val userTargets = listOf(-1, 0, 1, 4, 6, 12, 16, 20, 24)
        val thermalStates = listOf(ThermalPressure.NONE, ThermalPressure.THROTTLING)

        for (status in backends) {
            for (deviceTier in DeviceTier.entries) {
                for (governorTier in BudgetTier.entries) {
                    val governorBudget = AdaptiveFrameGovernor.previewBudgetSnapshot(
                        tier = governorTier,
                        deviceTier = deviceTier,
                    )
                    for (batterySaver in listOf(false, true)) {
                        for (thermalPressure in thermalStates) {
                            val thermalActive = thermalPressure == ThermalPressure.THROTTLING
                            val cap = resolveGraphicsControlCapabilities(
                                status = status,
                                deviceTier = deviceTier,
                                batterySaverEnabled = batterySaver,
                                thermalProtectionActive = thermalActive,
                                governorBudgetTier = governorTier,
                            )
                            for (effectsTier in EffectsBudgetTier.entries) {
                                for (userMaxLocalLights in userTargets) {
                                    val resolved = SharedEffectsBudgetResolver.resolve(
                                        preset = GraphicsPreset.MID,
                                        deviceTier = deviceTier,
                                        drawDistanceMeters = 128f,
                                        governorBudget = governorBudget,
                                        batterySaverEnabled = batterySaver,
                                        thermalPressure = thermalPressure,
                                        effectsBudgetTier = effectsTier,
                                        userMaxLocalLights = userMaxLocalLights,
                                    )
                                    val expectedActiveLights = if (status.activeBackend == RenderEngineBackend.OPENGL_ES) {
                                        resolved.maxGlesLocalLights
                                    } else {
                                        resolved.maxFilamentLocalLights
                                    }
                                    val uiState = cap.resolveLocalLightsControlState(
                                        effectsBudgetTier = effectsTier,
                                        userMaxLocalLights = userMaxLocalLights,
                                        localLightScale = governorBudget.localLightScale,
                                    )
                                    assertEquals(
                                        "Mismatch for backend=${status.activeBackend}, tier=$deviceTier, " +
                                            "gov=$governorTier, battery=$batterySaver, thermal=$thermalPressure, " +
                                            "effects=$effectsTier, userLights=$userMaxLocalLights",
                                        expectedActiveLights,
                                        uiState.effectiveMaxLocalLights,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
