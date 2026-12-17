package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.theme.ColorContrast
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that [contrastSafeContactColor] enforces WCAG AA contrast
 * for all 10 [ContactSets.PALETTE_COLORS] presets and arbitrary custom ARGB values on both
 * dark (`#121A1C`) and light (`#FFFFFF`) surfaces.
 */
class ContactSetsContrastTest {

    private val darkSurface = Color(0xFF121A1C)
    private val lightSurface = Color(0xFFFFFFFF)

    @Test
    fun allPaletteColorsMeetWcagAaTextContrastOnDarkAndLightSurfaces() {
        for (argb in ContactSets.PALETTE_COLORS) {
            val onDark = contrastSafeContactColor(
                colorArgb = argb,
                surface = darkSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            val darkRatio = ColorContrast.contrastRatio(onDark, darkSurface)
            assertTrue(
                "Preset 0x${argb.toString(16)} on dark #121A1C had contrast $darkRatio < ${ColorContrast.WCAG_AA_TEXT}",
                darkRatio >= ColorContrast.WCAG_AA_TEXT,
            )

            val onLight = contrastSafeContactColor(
                colorArgb = argb,
                surface = lightSurface,
                minRatio = ColorContrast.WCAG_AA_TEXT,
            )
            val lightRatio = ColorContrast.contrastRatio(onLight, lightSurface)
            assertTrue(
                "Preset 0x${argb.toString(16)} on light #FFFFFF had contrast $lightRatio < ${ColorContrast.WCAG_AA_TEXT}",
                lightRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun allPaletteColorsMeetWcagAaChromeContrastForRadarMarkersOnDarkAndLightSurfaces() {
        for (argb in ContactSets.PALETTE_COLORS) {
            val onDark = contrastSafeContactColor(
                colorArgb = argb,
                surface = darkSurface,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val darkRatio = ColorContrast.contrastRatio(onDark, darkSurface)
            assertTrue(
                "Radar preset 0x${argb.toString(16)} on dark #121A1C had contrast $darkRatio < ${ColorContrast.WCAG_AA_CHROME}",
                darkRatio >= ColorContrast.WCAG_AA_CHROME,
            )

            val onLight = contrastSafeContactColor(
                colorArgb = argb,
                surface = lightSurface,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            val lightRatio = ColorContrast.contrastRatio(onLight, lightSurface)
            assertTrue(
                "Radar preset 0x${argb.toString(16)} on light #FFFFFF had contrast $lightRatio < ${ColorContrast.WCAG_AA_CHROME}",
                lightRatio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun customAndSentinelArgbValuesMeetWcagAaContrastOnDarkAndLightSurfaces() {
        val customValues = listOf(
            0xFF000000L, // pure black
            0xFFFFFFFFL, // pure white
            0xFF808080L, // mid gray
            0x00123456L, // translucent custom value sanitized to opaque
            0L, // sentinel falling back to DEFAULT_COLOR_ARGB
            -1L, // negative sentinel falling back to DEFAULT_COLOR_ARGB
        )
        for (argb in customValues) {
            val onDark = contrastSafeContactColor(argb, darkSurface, ColorContrast.WCAG_AA_TEXT)
            val onLight = contrastSafeContactColor(argb, lightSurface, ColorContrast.WCAG_AA_TEXT)
            assertTrue(
                "Custom ARGB 0x${argb.toString(16)} on dark surface must meet 4.5:1",
                ColorContrast.contrastRatio(onDark, darkSurface) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "Custom ARGB 0x${argb.toString(16)} on light surface must meet 4.5:1",
                ColorContrast.contrastRatio(onLight, lightSurface) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }
}
