package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroMoreLiveTileGridTest {

    @Test
    fun metroMoreTileColumnsScaleAcrossUltraCompactPhoneMediumTabletAndFontScaleBreakpoints() {
        assertEquals(1, metroMoreTileColumnsForWidth(0.dp))
        assertEquals(1, metroMoreTileColumnsForWidth(320.dp))
        assertEquals(1, metroMoreTileColumnsForWidth(359.dp))

        assertEquals(2, metroMoreTileColumnsForWidth(360.dp))
        assertEquals(2, metroMoreTileColumnsForWidth(411.dp))
        assertEquals(2, metroMoreTileColumnsForWidth(599.dp))

        assertEquals(3, metroMoreTileColumnsForWidth(600.dp))
        assertEquals(3, metroMoreTileColumnsForWidth(720.dp))
        assertEquals(3, metroMoreTileColumnsForWidth(839.dp))

        assertEquals(4, metroMoreTileColumnsForWidth(840.dp))
        assertEquals(4, metroMoreTileColumnsForWidth(1024.dp))
        assertEquals(4, metroMoreTileColumnsForWidth(1120.dp))

        assertEquals(2, metroMoreTileColumnsForWidth(360.dp, fontScale = 1.49f))
        assertEquals(1, metroMoreTileColumnsForWidth(360.dp, fontScale = 1.5f))
        assertEquals(1, metroMoreTileColumnsForWidth(600.dp, fontScale = 1.5f))
        assertEquals(1, metroMoreTileColumnsForWidth(1024.dp, fontScale = 2.0f))
    }

    @Test
    fun metroTileSubtitleColorMeetsWcagAaContrastAcrossAllPalettesAndContainerPairs() {
        val metroLayout = LayoutPacks.byKey("metro")
        assertTrue("Expected non-empty palette catalog", Palettes.ALL.isNotEmpty())

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroLayout)
            val pairs = metroMoreTileColorPairs(scheme)
            assertEquals(4, pairs.size)
            pairs.forEachIndexed { idx, (background, content) ->
                val resolved = resolveMetroTileSubtitleColor(
                    contentColor = content,
                    backgroundColor = background,
                )
                val ratio = ColorContrast.contrastRatio(resolved, background.copy(alpha = 1f))
                assertTrue(
                    "Expected Metro tile subtitle contrast >= ${ColorContrast.WCAG_AA_TEXT} for palette=${palette.key} pair=$idx, got $ratio",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }
}
