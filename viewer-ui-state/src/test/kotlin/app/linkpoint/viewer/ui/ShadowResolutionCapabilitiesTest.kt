package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShadowResolutionCapabilitiesTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun filamentDetail1AndDetail2CeilingsAndClampDetectionOn1080p() {
        val cap = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        val d1Half = cap.resolveShadowResolution(1, 0.5f, 1080, 1920)
        assertEquals(1024, d1Half.maxShadowMapSize)
        assertEquals(1024, d1Half.effectiveShadowMapSize)
        assertFalse(d1Half.isCapped)
        assertEquals(ShadowResolutionCapReason.DETAIL_LEVEL_CAP, d1Half.capReason)

        val d1One = cap.resolveShadowResolution(1, 1.0f, 1080, 1920)
        assertEquals(1024, d1One.maxShadowMapSize)
        assertEquals(1024, d1One.effectiveShadowMapSize)
        assertTrue(d1One.isCapped)

        val d1Max = cap.resolveShadowResolution(1, 1.5f, 1080, 1920)
        assertEquals(1024, d1Max.maxShadowMapSize)
        assertEquals(1024, d1Max.effectiveShadowMapSize)
        assertTrue(d1Max.isCapped)

        val d2Half = cap.resolveShadowResolution(2, 0.5f, 1080, 1920)
        assertEquals(2048, d2Half.maxShadowMapSize)
        assertEquals(1024, d2Half.effectiveShadowMapSize)
        assertFalse(d2Half.isCapped)

        val d2One = cap.resolveShadowResolution(2, 1.0f, 1080, 1920)
        assertEquals(2048, d2One.maxShadowMapSize)
        assertEquals(2048, d2One.effectiveShadowMapSize)
        assertFalse(d2One.isCapped)

        val d2Max = cap.resolveShadowResolution(2, 1.5f, 1080, 1920)
        assertEquals(2048, d2Max.maxShadowMapSize)
        assertEquals(2048, d2Max.effectiveShadowMapSize)
        assertTrue(d2Max.isCapped)

        val d2Small = cap.resolveShadowResolution(2, 0.5f, 720, 1280)
        assertEquals(2048, d2Small.maxShadowMapSize)
        assertEquals(512, d2Small.effectiveShadowMapSize)
        assertFalse(d2Small.isCapped)
    }

    @Test
    fun glesClampsBaseDimBeforeScaling() {
        val cap = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.STANDARD,
        )

        val half = cap.resolveShadowResolution(2, 0.5f, 1080, 1920)
        assertEquals(2048, half.maxShadowMapSize)
        assertEquals(976, half.effectiveShadowMapSize)
        assertFalse(half.isCapped)

        val one = cap.resolveShadowResolution(2, 1.0f, 1080, 1920)
        assertEquals(2048, one.maxShadowMapSize)
        assertEquals(1936, one.effectiveShadowMapSize)
        assertFalse(one.isCapped)

        val max = cap.resolveShadowResolution(2, 1.5f, 1080, 1920)
        assertEquals(2048, max.maxShadowMapSize)
        assertEquals(2048, max.effectiveShadowMapSize)
        assertTrue(max.isCapped)
    }

    @Test
    fun constrainedTierBatterySaverThermalAndZeroViewportFallback() {
        val constrained = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        ).resolveShadowResolution(2, 1.5f, 1080, 1920)
        assertEquals(1024, constrained.maxShadowMapSize)
        assertEquals(1024, constrained.effectiveShadowMapSize)
        assertTrue(constrained.isCapped)
        assertEquals(ShadowResolutionCapReason.CONSTRAINED_TIER, constrained.capReason)

        val gles3ConstrainedCap = resolveGraphicsControlCapabilities(
            status = glesStatus,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(gles3ConstrainedCap.sunMoonShadowEnabled)
        assertFalse(gles3ConstrainedCap.projectorsShadowEnabled)
        assertEquals(1, gles3ConstrainedCap.effectiveShadowDetail(2))
        assertEquals(1, gles3ConstrainedCap.effectiveShadowDetail(1))
        val gles3ConstrainedRes = gles3ConstrainedCap.resolveShadowResolution(1, 1.5f, 1080, 1920)
        assertEquals(1024, gles3ConstrainedRes.maxShadowMapSize)
        assertEquals(1024, gles3ConstrainedRes.effectiveShadowMapSize)
        assertTrue(gles3ConstrainedRes.isCapped)
        assertEquals(ShadowResolutionCapReason.CONSTRAINED_TIER, gles3ConstrainedRes.capReason)

        val battery = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            batterySaverEnabled = true,
        ).resolveShadowResolution(2, 1.0f, 1080, 1920)
        assertEquals(1024, battery.maxShadowMapSize)
        assertEquals(1024, battery.effectiveShadowMapSize)
        assertTrue(battery.isCapped)
        assertEquals(ShadowResolutionCapReason.BATTERY_SAVER, battery.capReason)

        val thermal = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.HIGH_END,
            thermalProtectionActive = true,
        ).resolveShadowResolution(2, 1.0f, 1080, 1920)
        assertEquals(1024, thermal.maxShadowMapSize)
        assertEquals(1024, thermal.effectiveShadowMapSize)
        assertTrue(thermal.isCapped)
        assertEquals(ShadowResolutionCapReason.THERMAL_OR_GPU_LIMIT, thermal.capReason)

        val zeroViewport = resolveGraphicsControlCapabilities(
            status = filamentStatus,
            deviceTier = DeviceTier.STANDARD,
        ).resolveShadowResolution(2, 1.5f, 0, 0)
        assertEquals(2048, zeroViewport.maxShadowMapSize)
        assertNull(zeroViewport.effectiveShadowMapSize)
        assertFalse(zeroViewport.isCapped)
    }
}
