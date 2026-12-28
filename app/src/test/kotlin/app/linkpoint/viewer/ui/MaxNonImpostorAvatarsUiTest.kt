package app.linkpoint.viewer.ui

import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class MaxNonImpostorAvatarsUiTest {
    @Test
    fun sliderMappingRoundTripsAutoNumericAndUnlimitedStops() {
        assertEquals(0f, maxNonImpostorAvatarsToSliderValue(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO), 0f)
        assertEquals(1f, maxNonImpostorAvatarsToSliderValue(1), 0f)
        assertEquals(12f, maxNonImpostorAvatarsToSliderValue(12), 0f)
        assertEquals(65f, maxNonImpostorAvatarsToSliderValue(65), 0f)
        assertEquals(66f, maxNonImpostorAvatarsToSliderValue(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED), 0f)

        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, sliderValueToMaxNonImpostorAvatars(0f))
        assertEquals(1, sliderValueToMaxNonImpostorAvatars(1f))
        assertEquals(12, sliderValueToMaxNonImpostorAvatars(12f))
        assertEquals(65, sliderValueToMaxNonImpostorAvatars(65f))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED, sliderValueToMaxNonImpostorAvatars(66f))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO, sliderValueToMaxNonImpostorAvatars(-5f))
        assertEquals(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_UNLIMITED, sliderValueToMaxNonImpostorAvatars(100f))
    }

    @Test
    fun quickPrefsCatalogIncludesMaxNonImpostorAvatarsSlider() {
        val entry = QuickPrefsCatalog.findByPrefKey("max_non_impostor_avatars")
        assertNotNull(entry)
    }
}
