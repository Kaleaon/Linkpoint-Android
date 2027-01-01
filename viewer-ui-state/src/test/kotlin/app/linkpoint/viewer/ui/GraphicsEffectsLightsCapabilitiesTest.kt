package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class GraphicsEffectsLightsCapabilitiesTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    private val filamentStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.FILAMENT,
        activeBackend = RenderEngineBackend.FILAMENT,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    private val glesStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.OPENGL_ES,
        activeBackend = RenderEngineBackend.OPENGL_ES,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    @Test
    fun localLightsControlStateRespectsFilamentAndOpenGlEsBackendCaps() {
        val filamentCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        val glesCap = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        val expectedByTier = listOf(
            Triple(EffectsBudgetTier.LOW, 6, 4),
            Triple(EffectsBudgetTier.MEDIUM, 16, 12),
            Triple(EffectsBudgetTier.HIGH, 20, 16),
            Triple(EffectsBudgetTier.ULTRA, 24, 24),
        )
        for ((tier, expectedFilament, expectedGles) in expectedByTier) {
            val filamentState = filamentCap.resolveLocalLightsControlState(
                effectsBudgetTier = tier,
                userMaxLocalLights = 24,
            )
            assertEquals(expectedFilament, filamentState.hardwareLocalLightsCeiling)
            assertEquals(expectedFilament, filamentState.effectiveMaxLocalLights)
            assertEquals(expectedFilament < 24, filamentState.isCapped)
            assertNull(filamentState.badgeKey)

            val glesState = glesCap.resolveLocalLightsControlState(
                effectsBudgetTier = tier,
                userMaxLocalLights = 24,
            )
            assertEquals(expectedGles, glesState.hardwareLocalLightsCeiling)
            assertEquals(expectedGles, glesState.effectiveMaxLocalLights)
            assertEquals(expectedGles < 24, glesState.isCapped)
            val expectedBadge = if (expectedGles < expectedFilament) {
                GraphicsCapabilityBadgeKey.HARDWARE_LIMIT
            } else {
                null
            }
            assertEquals(expectedBadge, glesState.badgeKey)
        }
    }

    @Test
    fun localLightsControlStateAppliesHardThrottleGovernorAndConstrainedCapsWhileKeepingOffUncapped() {
        val batteryCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = true,
        )
        val batteryUltra24 = batteryCap.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
            userMaxLocalLights = 24,
        )
        assertEquals(6, batteryUltra24.effectiveMaxLocalLights)
        assertTrue(batteryUltra24.isCapped)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryUltra24.badgeKey)

        val batteryOff = batteryCap.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
            userMaxLocalLights = RenderSettingBounds.MAX_LOCAL_LIGHTS_OFF,
        )
        assertEquals(0, batteryOff.effectiveMaxLocalLights)
        assertFalse(batteryOff.isCapped)
        assertNull(batteryOff.badgeKey)

        val batteryAuto = batteryCap.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.MEDIUM,
            userMaxLocalLights = RenderSettingBounds.MAX_LOCAL_LIGHTS_AUTO,
        )
        assertEquals(4, batteryAuto.effectiveMaxLocalLights)
        assertTrue(batteryAuto.isCapped)
        assertEquals(GraphicsCapabilityBadgeKey.BATTERY_SAVER, batteryAuto.badgeKey)

        val thermalCap = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.HIGH_END,
            thermalProtectionActive = true,
        )
        val thermalLow = thermalCap.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.LOW,
            userMaxLocalLights = 24,
        )
        assertEquals(1, thermalLow.effectiveMaxLocalLights)
        assertTrue(thermalLow.isCapped)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, thermalLow.badgeKey)

        val balancedCap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        val balancedUltra = balancedCap.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
            userMaxLocalLights = 24,
            localLightScale = 0.5f,
        )
        assertEquals(12, balancedUltra.effectiveMaxLocalLights)
        assertTrue(balancedUltra.isCapped)
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedUltra.badgeKey)

        val constrainedGles = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val constrainedUltra = constrainedGles.resolveLocalLightsControlState(
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
            userMaxLocalLights = 24,
        )
        assertEquals(4, constrainedUltra.effectiveMaxLocalLights)
        assertTrue(constrainedUltra.isCapped)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedUltra.badgeKey)
    }

    @Test
    fun effectsBudgetControlStateCapsTierAndSelectsDynamicSummaryKey() {
        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val constrainedUltra = constrained.resolveEffectsBudgetControlState(EffectsBudgetTier.ULTRA)
        assertEquals(EffectsBudgetTier.LOW, constrainedUltra.maxAllowedTier)
        assertEquals(EffectsBudgetTier.LOW, constrainedUltra.effectiveTier)
        assertEquals(6, constrainedUltra.effectiveMaxLocalLights)
        assertTrue(constrainedUltra.isTierCapped)
        assertTrue(constrained.isEffectsBudgetTierEnabled(EffectsBudgetTier.LOW))
        assertFalse(constrained.isEffectsBudgetTierEnabled(EffectsBudgetTier.MEDIUM))
        assertFalse(constrained.isEffectsBudgetTierEnabled(EffectsBudgetTier.HIGH))
        assertFalse(constrained.isEffectsBudgetTierEnabled(EffectsBudgetTier.ULTRA))
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedUltra.badgeKey)
        assertEquals(EffectsBudgetSummaryKey.CONSTRAINED_TIER, constrainedUltra.summaryKey)

        val balanced = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        val balancedHigh = balanced.resolveEffectsBudgetControlState(
            requestedTier = EffectsBudgetTier.HIGH,
            localLightScale = 0.5f,
        )
        assertEquals(EffectsBudgetTier.MEDIUM, balancedHigh.maxAllowedTier)
        assertEquals(EffectsBudgetTier.MEDIUM, balancedHigh.effectiveTier)
        assertEquals(10, balancedHigh.effectiveMaxLocalLights)
        assertTrue(balanced.isEffectsBudgetTierEnabled(EffectsBudgetTier.LOW))
        assertTrue(balanced.isEffectsBudgetTierEnabled(EffectsBudgetTier.MEDIUM))
        assertFalse(balanced.isEffectsBudgetTierEnabled(EffectsBudgetTier.HIGH))
        assertFalse(balanced.isEffectsBudgetTierEnabled(EffectsBudgetTier.ULTRA))
        assertEquals(GraphicsCapabilityBadgeKey.GOVERNOR_BALANCED, balancedHigh.badgeKey)
        assertEquals(EffectsBudgetSummaryKey.GOVERNOR_BALANCED, balancedHigh.summaryKey)

        val glesStandard = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        val glesMed = glesStandard.resolveEffectsBudgetControlState(EffectsBudgetTier.MEDIUM)
        assertEquals(EffectsBudgetTier.ULTRA, glesMed.maxAllowedTier)
        assertEquals(EffectsBudgetTier.MEDIUM, glesMed.effectiveTier)
        assertEquals(12, glesMed.effectiveMaxLocalLights)
        assertFalse(glesMed.isTierCapped)
        assertNull(glesMed.badgeKey)
        assertEquals(EffectsBudgetSummaryKey.GLES_LIGHT_CAP, glesMed.summaryKey)

        val filamentStandard = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )
        val unrestricted = filamentStandard.resolveEffectsBudgetControlState(EffectsBudgetTier.HIGH)
        assertEquals(EffectsBudgetTier.HIGH, unrestricted.effectiveTier)
        assertEquals(20, unrestricted.effectiveMaxLocalLights)
        assertNull(unrestricted.badgeKey)
        assertEquals(EffectsBudgetSummaryKey.UNRESTRICTED, unrestricted.summaryKey)
    }
}
