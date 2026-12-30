package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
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
    fun metroMoreTileColumnsStepDownAcrossCompactStandardAndComfortableDensityTokens() {
        val compactTokens = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val metroTokens = LookResolver.densityTokensFor(LayoutPacks.METRO)
        val standardTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortableTokens = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        // COMPACT and Metro default tokens keep 2/3/4 columns at standard phone/medium/tablet widths.
        assertEquals(2, metroMoreTileColumnsForWidth(360.dp, densityTokens = compactTokens))
        assertEquals(2, metroMoreTileColumnsForWidth(360.dp, densityTokens = metroTokens))
        assertEquals(3, metroMoreTileColumnsForWidth(600.dp, densityTokens = metroTokens))
        assertEquals(4, metroMoreTileColumnsForWidth(840.dp, densityTokens = metroTokens))
        assertEquals(1, metroMoreTileColumnsForWidth(1024.dp, fontScale = 1.5f, densityTokens = metroTokens))

        // STANDARD density keeps 2 columns at 360dp (85dp text width >= 80dp floor) and steps down
        // when wider card/screen padding narrows remaining text width below 80dp.
        assertEquals(2, metroMoreTileColumnsForWidth(360.dp, densityTokens = standardTokens))
        assertEquals(3, metroMoreTileColumnsForWidth(600.dp, densityTokens = standardTokens))
        assertEquals(4, metroMoreTileColumnsForWidth(840.dp, densityTokens = standardTokens))
        val tighterStandardTokens = standardTokens.copy(cardPadding = 16.dp)
        assertEquals(1, metroMoreTileColumnsForWidth(360.dp, densityTokens = tighterStandardTokens))
        assertEquals(2, metroMoreTileColumnsForWidth(411.dp, densityTokens = tighterStandardTokens))

        // COMFORTABLE density steps down from 2 columns to 1 at 360dp (65dp text width < 80dp floor)
        // and recovers multi-column layouts once width provides >= 80dp per tile.
        assertEquals(1, metroMoreTileColumnsForWidth(360.dp, densityTokens = comfortableTokens))
        assertEquals(2, metroMoreTileColumnsForWidth(411.dp, densityTokens = comfortableTokens))
        assertEquals(3, metroMoreTileColumnsForWidth(600.dp, densityTokens = comfortableTokens))
        assertEquals(4, metroMoreTileColumnsForWidth(840.dp, densityTokens = comfortableTokens))
        assertEquals(1, metroMoreTileColumnsForWidth(1024.dp, fontScale = 1.5f, densityTokens = comfortableTokens))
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

    @Test
    fun metroTileSubtitleColorMeetsHighContrastFloorAcrossAllPalettesAndContainerPairs() {
        val metroLayout = LayoutPacks.byKey("metro")
        assertTrue("Expected non-empty palette catalog", Palettes.ALL.isNotEmpty())

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, metroLayout, highContrast = true)
            val pairs = metroMoreTileColorPairs(scheme)
            assertEquals(4, pairs.size)
            pairs.forEachIndexed { idx, (background, content) ->
                val resolved = resolveMetroTileSubtitleColor(
                    contentColor = content,
                    backgroundColor = background,
                    minContrast = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                val ratio = ColorContrast.contrastRatio(resolved, background.copy(alpha = 1f))
                assertTrue(
                    "Expected High Contrast Metro tile subtitle contrast >= ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT} for palette=${palette.key} pair=$idx, got $ratio",
                    ratio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }
        }
    }
}
