package app.linkpoint.viewer.theme

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SliderTrackStyleResolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun winampClassicUsesGeneratedSharpSliderTrackStyle() {
        assertEquals(SliderTrackStyle.SHARP, LayoutPacks.WINAMP.sliderTrackStyle)
        assertEquals(SliderTrackStyle.SHARP, resolveSliderTrackStyle(LayoutPacks.WINAMP))
        assertEquals(
            SliderTrackStyle.CHAMFERED,
            resolveSliderTrackStyle(LayoutPacks.WINAMP.copy(sliderTrackStyle = SliderTrackStyle.CHAMFERED)),
        )
    }

    @Test
    fun macAquaUsesGeneratedRoundedSliderTrackStyle() {
        assertEquals(SliderTrackStyle.ROUNDED, LayoutPacks.MAC_AQUA.sliderTrackStyle)
        assertEquals(SliderTrackStyle.ROUNDED, resolveSliderTrackStyle(LayoutPacks.MAC_AQUA))
        assertEquals(
            SliderTrackStyle.CHAMFERED,
            resolveSliderTrackStyle(LayoutPacks.MAC_AQUA.copy(sliderTrackStyle = SliderTrackStyle.CHAMFERED)),
        )
    }

    @Test
    fun orbitalHudUsesGeneratedSegmentedPillsSliderTrackStyle() {
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, LayoutPacks.ORBITAL.sliderTrackStyle)
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, resolveSliderTrackStyle(LayoutPacks.ORBITAL))
        assertEquals(
            SliderTrackStyle.CHAMFERED,
            resolveSliderTrackStyle(LayoutPacks.ORBITAL.copy(sliderTrackStyle = SliderTrackStyle.CHAMFERED)),
        )
    }

    @Test
    fun nonExemptedPacksConsumeLayoutPackSliderTrackStyle() {
        val legacyExempted = setOf(
            NavChrome.PSP_XMB,
            NavChrome.WIN95_CLASSIC,
        )
        for (pack in LayoutPacks.ALL) {
            if (pack.navChrome in legacyExempted) continue
            assertEquals(
                "Expected ${pack.key} (${pack.navChrome}) to resolve from layout.sliderTrackStyle",
                pack.sliderTrackStyle,
                resolveSliderTrackStyle(pack),
            )
            val alternate = if (pack.sliderTrackStyle == SliderTrackStyle.SHARP) {
                SliderTrackStyle.CHAMFERED
            } else {
                SliderTrackStyle.SHARP
            }
            assertEquals(
                "Expected ${pack.key} (${pack.navChrome}) to honor overridden layout.sliderTrackStyle",
                alternate,
                resolveSliderTrackStyle(pack.copy(sliderTrackStyle = alternate)),
            )
        }
    }

    @Test
    fun legacyExemptedPacksKeepExplicitOverrides() {
        assertEquals(SliderTrackStyle.SHARP, resolveSliderTrackStyle(LayoutPacks.WIN95))
        assertEquals(SliderTrackStyle.ROUNDED, resolveSliderTrackStyle(LayoutPacks.PSP_XMB))
    }
}
