package app.linkpoint.core

import app.linkpoint.core.scene.FilamentRenderPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaterShadowPolicyTest {

    @Test
    fun `shouldUseLitWaterShadows enables lit water only on Standard and High tiers when sun shadows are active and battery saver is off`() {
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = true,
            ),
        )
    }

    @Test
    fun `shouldUseLitWaterShadows shadowDetail overload respects shadowDetail, deviceTier, and batterySaver`() {
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                shadowDetail = 0,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                shadowDetail = 1,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLitWaterShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = true,
            ),
        )
    }
}
