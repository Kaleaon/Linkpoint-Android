package app.linkpoint.viewer.ui

import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarQualityControlsTest {
    @Test
    fun avatarLodSliderRoundTripsMatchWorldAndOverrides() {
        assertEquals(
            AVATAR_LOD_SLIDER_MIN,
            avatarLodFactorToSliderValue(RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD),
            1e-4f,
        )
        assertEquals(
            RenderSettingBounds.AVATAR_LOD_FACTOR_MATCH_WORLD,
            sliderValueToAvatarLodFactor(AVATAR_LOD_SLIDER_MIN),
            1e-4f,
        )
        assertEquals(1.5f, avatarLodFactorToSliderValue(1.5f), 1e-4f)
        assertEquals(1.5f, sliderValueToAvatarLodFactor(1.5f), 1e-4f)
        assertEquals(4.0f, sliderValueToAvatarLodFactor(5.0f), 1e-4f)
    }

    @Test
    fun avatarDrawDistanceSliderRoundTripsMatchWorldAndOverrides() {
        assertEquals(
            AVATAR_DRAW_DISTANCE_SLIDER_MIN,
            avatarDrawDistanceToSliderValue(RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD),
            1e-4f,
        )
        assertEquals(
            RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
            sliderValueToAvatarDrawDistance(AVATAR_DRAW_DISTANCE_SLIDER_MIN),
            1e-4f,
        )
        assertEquals(64f, avatarDrawDistanceToSliderValue(64f), 1e-4f)
        assertEquals(64f, sliderValueToAvatarDrawDistance(65f), 1e-4f)
        assertEquals(512f, sliderValueToAvatarDrawDistance(600f), 1e-4f)
    }

    @Test
    fun maxAttachmentsPerAvatarSliderRoundTripsAutoNumericAndUnlimited() {
        assertEquals(
            MAX_ATTACHMENTS_SLIDER_MIN,
            maxAttachmentsPerAvatarToSliderValue(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO),
            1e-4f,
        )
        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_AUTO,
            sliderValueToMaxAttachmentsPerAvatar(MAX_ATTACHMENTS_SLIDER_MIN),
        )
        assertEquals(
            MAX_ATTACHMENTS_SLIDER_MAX,
            maxAttachmentsPerAvatarToSliderValue(RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED),
            1e-4f,
        )
        assertEquals(
            RenderSettingBounds.MAX_ATTACHMENTS_PER_AVATAR_UNLIMITED,
            sliderValueToMaxAttachmentsPerAvatar(MAX_ATTACHMENTS_SLIDER_MAX),
        )
        assertEquals(24f, maxAttachmentsPerAvatarToSliderValue(24), 1e-4f)
        assertEquals(24, sliderValueToMaxAttachmentsPerAvatar(24f))
    }
}
