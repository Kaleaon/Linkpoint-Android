package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SkinControlBorderWidthTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveSkinControlBorderWidthHonorsBaseFloorHighContrastAndCustomBorderWidth() {
        val palette = Palettes.ALL.first()
        val pack = LayoutPacks.POLISHED
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)

        val normalLook = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = false,
        )
        assertEquals(1.dp, resolveSkinControlBorderWidth(normalLook))
        assertEquals(1.dp, resolveSkinControlBorderWidth(normalLook, 0.75.dp))
        assertEquals(1.25.dp, resolveSkinControlBorderWidth(normalLook, 1.25.dp))
        assertEquals(1.5.dp, resolveSkinControlBorderWidth(normalLook, 1.5.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(normalLook, 2.dp))

        val highContrastLook = LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 0.75.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 1.25.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 1.5.dp))
        assertEquals(2.dp, resolveSkinControlBorderWidth(highContrastLook, 2.dp))

        val customPack = pack.copy(borderWidth = 3.dp)
        val customWideLook = LookResolver.resolve(
            layout = customPack,
            colorScheme = buildLinkpointColorScheme(palette, customPack),
            extra = buildLinkpointExtraColors(palette, customPack),
            highContrast = false,
        )
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook))
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook, 1.5.dp))
        assertEquals(3.dp, resolveSkinControlBorderWidth(customWideLook, 2.dp))
    }

    @Test
    fun sharpAndChamferedSliderTrackStrokeWidthHonorsHighContrastAndCustomBorderWidth() {
        val palette = Palettes.ALL.first()
        val cases = listOf(
            LayoutPacks.BRUTALIST to SliderTrackStyle.SHARP,
            LayoutPacks.METRO to SliderTrackStyle.SHARP,
            LayoutPacks.CYBERPUNK to SliderTrackStyle.CHAMFERED,
            LayoutPacks.STARGATE to SliderTrackStyle.CHAMFERED,
        )

        for ((pack, expectedTrackStyle) in cases) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val normalLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = false,
            )
            assertEquals(
                "Unexpected track style for ${pack.key}",
                expectedTrackStyle,
                normalLook.sliderTrackStyle,
            )
            assertEquals(
                "Normal track stroke for ${pack.key}",
                normalLook.controlBorderWidth,
                resolveSkinSliderTrackStrokeWidth(normalLook, expectedTrackStyle),
            )

            val highContrastLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                highContrast = true,
            )
            val highContrastWidth = resolveSkinSliderTrackStrokeWidth(highContrastLook, expectedTrackStyle)
            assertTrue(
                "High Contrast track stroke for ${pack.key} must be >= 2.dp, was $highContrastWidth",
                highContrastWidth >= 2.dp,
            )

            val customPack = pack.copy(borderWidth = 3.dp)
            val customWideLook = LookResolver.resolve(
                layout = customPack,
                colorScheme = buildLinkpointColorScheme(palette, customPack),
                extra = buildLinkpointExtraColors(palette, customPack),
                highContrast = false,
            )
            assertEquals(
                "Custom 3.dp track stroke for ${pack.key}",
                3.dp,
                resolveSkinSliderTrackStrokeWidth(customWideLook, expectedTrackStyle),
            )
        }
    }
}
