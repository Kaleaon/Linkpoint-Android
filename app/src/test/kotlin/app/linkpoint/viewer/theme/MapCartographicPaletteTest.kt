package app.linkpoint.viewer.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared world-map/minimap cartographic palette must stay legible under
 * every canonical palette: each ink/background pair it hands to map chrome
 * meets WCAG AA for text, whatever the underlying theme tokens are.
 */
class MapCartographicPaletteTest {

    @Test
    fun everyPaletteYieldsAaMapChromePairs() {
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val map = buildLinkpointExtraColors(palette).mapCartographicPalette()
            assertTrue(
                "${palette.key} overlay ink/scrim",
                ColorContrast.contrastRatio(map.overlayInk, map.overlayScrim) >=
                    ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key} badge foreground/background",
                ColorContrast.contrastRatio(map.badgeForeground, map.badgeBackground) >=
                    ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key} water chrome accent/water",
                ColorContrast.contrastRatio(map.waterChromeAccent, map.water) >=
                    ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun derivedColoursAreOpaque() {
        for (palette in Palettes.ALL) {
            val map = buildLinkpointExtraColors(palette).mapCartographicPalette()
            for (color in listOf(
                map.water,
                map.waterChromeAccent,
                map.overlayScrim,
                map.overlayInk,
                map.badgeBackground,
                map.badgeForeground,
            )) {
                assertEquals("${palette.key} alpha", 1f, color.alpha, 0f)
            }
        }
    }

    @Test
    fun derivationIsDeterministic() {
        val extra = buildLinkpointExtraColors(Palettes.ALL.first())
        assertEquals(extra.mapCartographicPalette(), extra.mapCartographicPalette())
    }
}
