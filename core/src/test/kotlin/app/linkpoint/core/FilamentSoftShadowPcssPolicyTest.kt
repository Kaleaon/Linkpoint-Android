package app.linkpoint.core

import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentSoftShadowPcssPolicyTest {

    @Test
    fun softShadowPcssRequestedOverridesPresetDefaultWhenUncapped() {
        val highTierUltraPcssOff = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 6,
            dynamicSkyIbl = true,
            deviceTier = DeviceTier.HIGH_END,
            directionalContactShadowsActive = false,
            softShadowPcssRequested = false,
        )
        assertEquals(FilamentShadowType.PCF, highTierUltraPcssOff.shadowType)
        assertNull(highTierUltraPcssOff.softShadowOptions)
        // Internal tier-anchored knobs stay anchored to presetLevel = 6.
        assertEquals(FilamentQualityLevel.HIGH, highTierUltraPcssOff.hdrColorBufferQuality)
        assertTrue(highTierUltraPcssOff.ssaoBentNormals)
        assertTrue(highTierUltraPcssOff.ssaoSsctEnabled)

        val highTierLowMidPcssOn = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 1,
            deviceTier = DeviceTier.HIGH_END,
            softShadowPcssRequested = true,
        )
        assertEquals(FilamentShadowType.PCSS, highTierLowMidPcssOn.shadowType)
        assertNotNull(highTierLowMidPcssOn.softShadowOptions)
        // Internal tier-anchored knobs stay anchored to presetLevel = 1.
        assertEquals(FilamentQualityLevel.MEDIUM, highTierLowMidPcssOn.hdrColorBufferQuality)
        assertFalse(highTierLowMidPcssOn.ssaoBentNormals)
        assertFalse(highTierLowMidPcssOn.ssaoSsctEnabled)
    }

    @Test
    fun capsOverrideSoftShadowPcssRequested() {
        val batterySaver = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 6,
            batterySaver = true,
            deviceTier = DeviceTier.HIGH_END,
            softShadowPcssRequested = true,
        )
        assertEquals(FilamentShadowType.PCF, batterySaver.shadowType)

        val thermalThrottled = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 6,
            thermalThrottling = true,
            deviceTier = DeviceTier.HIGH_END,
            softShadowPcssRequested = true,
        )
        assertEquals(FilamentShadowType.PCF, thermalThrottled.shadowType)

        val constrained = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 6,
            deviceTier = DeviceTier.CONSTRAINED,
            softShadowPcssRequested = true,
        )
        assertEquals(FilamentShadowType.PCF, constrained.shadowType)
    }
}
