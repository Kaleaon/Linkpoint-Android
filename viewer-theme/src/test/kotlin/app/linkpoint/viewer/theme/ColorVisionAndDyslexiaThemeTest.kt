package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.isSpecified
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sqrt

class ColorVisionAndDyslexiaThemeTest {

    @Test
    fun colorVisionModeRoundTripsStorageKeysAndFallsBackToOff() {
        for (mode in ColorVisionMode.entries) {
            assertEquals(mode, ColorVisionMode.fromStorageKey(mode.storageKey))
        }
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey(null))
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey(""))
        assertEquals(ColorVisionMode.OFF, ColorVisionMode.fromStorageKey("unknown_mode"))
    }

    @Test
    fun cvdPalettesMaintainWcagContrastAndSimulatedSeparationAcrossLightAndDark() {
        val samplePalettes = listOf(
            Palettes.byKey("dark"),
            Palettes.byKey("light"),
            Palettes.byKey("amoled"),
            Palettes.byKey("solarized_light"),
        )
        val cvdModes = listOf(
            ColorVisionMode.PROTANOPIA,
            ColorVisionMode.DEUTERANOPIA,
            ColorVisionMode.TRITANOPIA,
        )

        for (palette in samplePalettes) {
            for (mode in cvdModes) {
                val cs = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.DEFAULT,
                    highContrast = false,
                    colorVisionMode = mode,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.DEFAULT,
                    scheme = cs,
                    highContrast = false,
                    colorVisionMode = mode,
                )

                // Text contrast >= 4.5:1 for onErrorContainer/errorContainer and semantic accents on surface.
                assertTrue(
                    "Expected errorContainer contrast >= 4.5 for ${palette.key}/$mode",
                    ColorContrast.contrastRatio(cs.onErrorContainer, cs.errorContainer) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Expected ok on surface >= 3.0 for ${palette.key}/$mode",
                    ColorContrast.contrastRatio(extra.ok, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Expected warn on surface >= 3.0 for ${palette.key}/$mode",
                    ColorContrast.contrastRatio(extra.warn, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Expected info on surface >= 3.0 for ${palette.key}/$mode",
                    ColorContrast.contrastRatio(extra.info, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Expected error on surface >= 3.0 for ${palette.key}/$mode",
                    ColorContrast.contrastRatio(cs.error, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
                )

                // Under CVD simulation, ok and error must remain clearly distinct.
                val simOk = ColorVisionPalette.simulateCvd(extra.ok, mode)
                val simError = ColorVisionPalette.simulateCvd(cs.error, mode)
                val distOkError = rgbDistance(simOk, simError)
                assertTrue(
                    "Expected simulated ok vs error separation >= 0.20 for ${palette.key}/$mode, got $distOkError",
                    distOkError >= 0.20f,
                )
            }
        }
    }

    @Test
    fun remapCustomColorLeavesOffUnchangedAndSeparatesConfusedHues() {
        val pureGreen = Color(0xFF00C853)
        val pureRed = Color(0xFFD50000)

        assertEquals(pureGreen, ColorVisionPalette.remapCustomColor(pureGreen, ColorVisionMode.OFF, isLight = false))
        assertEquals(pureRed, ColorVisionPalette.remapCustomColor(pureRed, ColorVisionMode.OFF, isLight = false))

        for (mode in listOf(ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA)) {
            val remappedGreen = ColorVisionPalette.remapCustomColor(pureGreen, mode, isLight = false)
            val remappedRed = ColorVisionPalette.remapCustomColor(pureRed, mode, isLight = false)
            assertNotEquals(pureGreen, remappedGreen)
            val simDist = rgbDistance(
                ColorVisionPalette.simulateCvd(remappedGreen, mode),
                ColorVisionPalette.simulateCvd(remappedRed, mode),
            )
            assertTrue("Expected remapped green/red separation >= 0.20 under $mode, got $simDist", simDist >= 0.20f)
        }
    }

    @Test
    fun dyslexiaReadingModeAppliesAtkinsonFontAndSpacingWithoutExpandingLabelSmall() {
        val baseline = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = false,
            dyslexiaReadingModeEnabled = false,
        )
        val dyslexia = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = false,
            dyslexiaReadingModeEnabled = true,
        )
        val dyslexiaLarge = LayoutPacks.typographyFor(
            pack = LayoutPacks.DEFAULT,
            largeTypeEnabled = true,
            dyslexiaReadingModeEnabled = true,
        )

        for (style in listOf(dyslexia.bodyLarge, dyslexia.bodyMedium, dyslexia.bodySmall)) {
            assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, style.fontFamily)
            assertTrue("Expected letterSpacing to be specified", style.letterSpacing.isSpecified)
            val letterSpacingEm = style.letterSpacing.value / style.fontSize.value
            assertTrue("Expected letterSpacingEm in [0.08, 0.12], got $letterSpacingEm", letterSpacingEm in 0.08f..0.12f)
            assertTrue("Expected lineHeight to be specified", style.lineHeight.isSpecified)
            assertTrue(
                "Expected lineHeight >= 1.5x fontSize, got ${style.lineHeight.value / style.fontSize.value}",
                style.lineHeight.value >= style.fontSize.value * 1.5f,
            )
        }

        // Composes multiplicatively with Large Type while maintaining >= 1.5x line height.
        assertTrue(dyslexiaLarge.bodyMedium.fontSize.value > dyslexia.bodyMedium.fontSize.value)
        assertTrue(dyslexiaLarge.bodyMedium.lineHeight.value >= dyslexiaLarge.bodyMedium.fontSize.value * 1.5f)
        assertEquals(PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT, dyslexiaLarge.bodyMedium.fontFamily)

        // Compact badge/labelSmall stays capped at MAX_LABEL_SMALL_LETTER_SPACING.
        assertEquals(baseline.labelSmall.fontFamily, dyslexia.labelSmall.fontFamily)
        if (dyslexia.labelSmall.letterSpacing.isSpecified) {
            assertTrue(dyslexia.labelSmall.letterSpacing.value <= LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING)
        }
    }

    @Test
    fun bundledFontAssetsStayWithinOfflineSizeBudget() {
        val candidates = listOf(
            File("src/main/res/font"),
            File("viewer-theme/src/main/res/font"),
        )
        val fontDir = candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer-theme/src/main/res/font from ${File(".").absolutePath}")
        val totalBytes = fontDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val maxBudgetBytes = 1_572_864L // 1.5 MiB
        assertTrue("Expected bundled fonts to include atkinson_hyperlegible_next.ttf", File(fontDir, "atkinson_hyperlegible_next.ttf").isFile)
        assertTrue("Expected total font size ($totalBytes B) <= 1.5 MiB ($maxBudgetBytes B)", totalBytes <= maxBudgetBytes)
    }

    private fun rgbDistance(a: Color, b: Color): Float {
        val dr = a.red - b.red
        val dg = a.green - b.green
        val db = a.blue - b.blue
        return sqrt(dr * dr + dg * dg + db * db)
    }
}
