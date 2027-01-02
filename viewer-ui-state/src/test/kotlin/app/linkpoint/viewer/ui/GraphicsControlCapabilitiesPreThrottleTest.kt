package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class GraphicsControlCapabilitiesPreThrottleTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    private val filamentStatus = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.FILAMENT,
        activeBackend = RenderEngineBackend.FILAMENT,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    private val gles3Status = RenderBackendStatus(
        requestedBackend = RenderEngineBackend.OPENGL_ES,
        activeBackend = RenderEngineBackend.OPENGL_ES,
        detectedGlesMajor = 3,
        detectedGlesMinor = 2,
    )

    @Test
    fun `PRE_THROTTLE surfaces THERMAL_PRE_THROTTLE badges for stepped-down controls while keeping core controls unlocked`() {
        for (status in listOf(filamentStatus, gles3Status)) {
            val preCap = resolveGraphicsControlCapabilities(
                status = status,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                thermalPreThrottle = true,
                governorBudgetTier = BudgetTier.BALANCED,
            )

            assertTrue(preCap.thermalPreThrottle)
            assertFalse(preCap.thermalProtectionActive)
            assertEquals(BudgetTier.BALANCED, preCap.governorBudgetTier)

            // Dynamic resolution locked on and capped at 90%
            assertTrue(preCap.dynamicResolutionLockedOn)
            assertFalse(preCap.dynamicResolutionEnabled)
            assertEquals(90, preCap.dynamicResolutionMaxScalePercent)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE, preCap.dynamicResolutionBadgeKey)
            assertEquals(
                DynamicResolutionSummaryKey.THERMAL_PRE_THROTTLE,
                preCap.dynamicResolutionSummaryKey(rawEnabled = false),
            )

            // Optional post-FX paused with THERMAL_PRE_THROTTLE badge/summary/notice
            assertFalse(preCap.optionalPostFxEnabled)
            assertFalse(preCap.glowBloomEnabled)
            assertFalse(preCap.godRaysEnabled)
            assertFalse(preCap.skyAuroraEnabled)
            assertFalse(preCap.adaptiveExposureEnabled)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE, preCap.optionalPostFxBadgeKey)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE, preCap.adaptiveExposureBadgeKey)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE, preCap.filamentBloomOptionsBadgeKey)
            assertEquals(GlowBloomSummaryKey.THERMAL_PRE_THROTTLE, preCap.glowBloomSummaryKey(rawGlowOn = true))
            assertEquals(
                AdaptiveExposureSummaryKey.THERMAL_PRE_THROTTLE,
                preCap.adaptiveExposureSummaryKey(rawEnabled = true),
            )
            assertEquals(
                BloomStrengthSummaryKey.THERMAL_PRE_THROTTLE,
                preCap.bloomStrengthSummaryKey(rawGlowOn = true),
            )
            assertEquals(OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE, preCap.godRaysSummaryKey)
            assertEquals(OptionalPostFxSummaryKey.THERMAL_PRE_THROTTLE, preCap.skyAuroraSummaryKey)
            assertEquals(PhototoolsPostFxNoticeKey.THERMAL_PRE_THROTTLE, preCap.phototoolsPostFxNoticeKey)

            // Anisotropy stays unlocked but capped at 4x
            assertTrue(preCap.anisotropyEnabled)
            assertEquals(4f, preCap.anisotropyMaxLevel, 0.001f)
            assertTrue(preCap.isAnisotropyLevelEnabled(1f))
            assertTrue(preCap.isAnisotropyLevelEnabled(2f))
            assertTrue(preCap.isAnisotropyLevelEnabled(4f))
            assertFalse(preCap.isAnisotropyLevelEnabled(8f))
            assertFalse(preCap.isAnisotropyLevelEnabled(16f))
            assertEquals(4f, preCap.effectiveAnisotropyLevel(16f), 0.001f)
            assertEquals(2f, preCap.effectiveAnisotropyLevel(2f), 0.001f)
            assertEquals(GraphicsCapabilityBadgeKey.THERMAL_PRE_THROTTLE, preCap.anisotropyBadgeKey)
            assertEquals(AnisotropySummaryKey.THERMAL_PRE_THROTTLE, preCap.anisotropySummaryKey)

            // Core controls remain unlocked and unbadged by thermal throttling
            assertTrue(preCap.sunMoonShadowEnabled)
            assertNull(preCap.sunMoonShadowBadgeKey)
            assertTrue(preCap.projectorsShadowEnabled)
            assertNull(preCap.projectorsShadowBadgeKey)
            assertTrue(preCap.terrainTriplanarEnabled)
            assertNull(preCap.terrainTriplanarBadgeKey)
            assertTrue(preCap.heavyPostAndAaEnabled)
            assertNull(preCap.antiAliasingBadgeKey)
            assertTrue(preCap.isAntiAliasingModeEnabled(AntiAliasingMode.FXAA))
            assertTrue(preCap.isAntiAliasingModeEnabled(AntiAliasingMode.MSAA_4X))
            assertTrue(preCap.ssaoEnabled)
            assertTrue(preCap.stereoPreviewEnabled)
            assertTrue(preCap.predictivePreloadEnabled)
            assertTrue(preCap.auroraWeatherEnabled)

            if (status == filamentStatus) {
                assertTrue(preCap.volumetricCloudsEnabled)
                assertNull(preCap.volumetricCloudsBadgeKey)
            }
        }
    }

    @Test
    fun `THROTTLED and hard constraints override PRE_THROTTLE and enforce full shedding`() {
        val throttled = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = false,
            thermalProtectionActive = true,
            thermalPreThrottle = true,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        assertTrue(throttled.thermalProtectionActive)
        assertFalse(throttled.thermalPreThrottle)
        assertEquals(BudgetTier.CONSERVE, throttled.governorBudgetTier)
        assertFalse(throttled.sunMoonShadowEnabled)
        assertFalse(throttled.volumetricCloudsEnabled)
        assertFalse(throttled.terrainTriplanarEnabled)
        assertFalse(throttled.anisotropyEnabled)
        assertEquals(0f, throttled.effectiveAnisotropyLevel(16f), 0.001f)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, throttled.anisotropyBadgeKey)
        assertEquals(AnisotropySummaryKey.THERMAL_THROTTLING, throttled.anisotropySummaryKey)
        assertEquals(GraphicsCapabilityBadgeKey.THERMAL_THROTTLING, throttled.optionalPostFxBadgeKey)
        assertEquals(PhototoolsPostFxNoticeKey.THERMAL_THROTTLING, throttled.phototoolsPostFxNoticeKey)

        val constrainedPre = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
            thermalPreThrottle = true,
            governorBudgetTier = BudgetTier.BALANCED,
        )
        assertFalse(constrainedPre.anisotropyEnabled)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedPre.anisotropyBadgeKey)
        assertEquals(GraphicsCapabilityBadgeKey.CONSTRAINED_TIER, constrainedPre.optionalPostFxBadgeKey)
        assertEquals(80, constrainedPre.dynamicResolutionMaxScalePercent)
    }
}
