package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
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
            for (tile in listOf(Color.Black, Color.White)) {
                val composite = ColorContrast.blend(tile, map.overlayScrim, MAP_LABEL_SCRIM_ALPHA)
                assertTrue(
                    "${palette.key} overlay ink/scrim composite over $tile",
                    ColorContrast.contrastRatio(map.overlayInk, composite) >=
                        ColorContrast.WCAG_AA_TEXT,
                )
            }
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
    fun midLuminanceScrimStillYieldsAaLabelComposite() {
        // No ink is AA against a mid-grey scrim at label alpha over both a
        // black and a white tile, so derivation must move the scrim itself.
        for ((scrim, ink) in listOf(
            Color(0xFF808080) to Color.White,
            Color(0xFFB0B0B0) to Color.Black,
        )) {
            val map = LinkpointColors(
                ok = Color.Green,
                warn = Color.Yellow,
                info = Color.Cyan,
                sky1 = Color.Blue,
                sky2 = Color.Blue,
                ground = Color.Gray,
                ground2 = Color.Black,
                badge = Color.Gray,
                onBadge = Color.Black,
                overlayScrim = scrim,
                onOverlayScrim = ink,
            ).mapCartographicPalette()
            for (tile in listOf(Color.Black, Color.White)) {
                val composite = ColorContrast.blend(tile, map.overlayScrim, MAP_LABEL_SCRIM_ALPHA)
                assertTrue(
                    "scrim $scrim ink ${map.overlayInk} over $tile",
                    ColorContrast.contrastRatio(map.overlayInk, composite) >=
                        ColorContrast.WCAG_AA_TEXT,
                )
            }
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

    @Test
    fun everyPaletteMeetsTextFloorInStandardAndOledVoidModesForHighContrastAndStandard() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.M3_EXPRESSIVE,
            "oledVoid" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                for (highContrast in listOf(false, true)) {
                    val tag = "${palette.key}×$modeName(hc=$highContrast)"
                    val floor = ColorContrast.textFloor(highContrast)
                    val scheme = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, layout, scheme, highContrast = highContrast)
                    if (!highContrast) {
                        assertEquals(
                            "$tag default mapCartographicPalette() must match highContrast=false",
                            extra.mapCartographicPalette(),
                            extra.mapCartographicPalette(highContrast = false),
                        )
                    }

                    val map = extra.mapCartographicPalette(highContrast = highContrast)
                    val overlayRatio = ColorContrast.contrastRatio(map.overlayInk, map.overlayScrim)
                    assertTrue(
                        "$tag overlay ink/scrim (${"%.2f".format(overlayRatio)}:1 < $floor:1)",
                        overlayRatio >= floor,
                    )
                    for (tile in listOf(Color.Black, Color.White)) {
                        val composite = ColorContrast.blend(tile, map.overlayScrim, MAP_LABEL_SCRIM_ALPHA)
                        val compositeRatio = ColorContrast.contrastRatio(map.overlayInk, composite)
                        assertTrue(
                            "$tag overlay ink/scrim composite over $tile (${"%.2f".format(compositeRatio)}:1 < $floor:1)",
                            compositeRatio >= floor,
                        )
                    }
                    val badgeRatio = ColorContrast.contrastRatio(map.badgeForeground, map.badgeBackground)
                    assertTrue(
                        "$tag badge foreground/background (${"%.2f".format(badgeRatio)}:1 < $floor:1)",
                        badgeRatio >= floor,
                    )
                    val waterRatio = ColorContrast.contrastRatio(map.waterChromeAccent, map.water)
                    assertTrue(
                        "$tag water chrome accent/water (${"%.2f".format(waterRatio)}:1 < $floor:1)",
                        waterRatio >= floor,
                    )
                }
            }
        }
    }

    @Test
    fun midLuminanceScrimStillYieldsHighContrastLabelComposite() {
        for ((scrim, ink) in listOf(
            Color(0xFF808080) to Color.White,
            Color(0xFFB0B0B0) to Color.Black,
        )) {
            val map = LinkpointColors(
                ok = Color.Green,
                warn = Color.Yellow,
                info = Color.Cyan,
                sky1 = Color.Blue,
                sky2 = Color.Blue,
                ground = Color.Gray,
                ground2 = Color.Black,
                badge = Color.Gray,
                onBadge = Color.Black,
                overlayScrim = scrim,
                onOverlayScrim = ink,
            ).mapCartographicPalette(highContrast = true)
            for (tile in listOf(Color.Black, Color.White)) {
                val composite = ColorContrast.blend(tile, map.overlayScrim, MAP_LABEL_SCRIM_ALPHA)
                val ratio = ColorContrast.contrastRatio(map.overlayInk, composite)
                assertTrue(
                    "scrim $scrim ink ${map.overlayInk} over $tile (${"%.2f".format(ratio)}:1 < 7.0:1)",
                    ratio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }
        }
    }
}
