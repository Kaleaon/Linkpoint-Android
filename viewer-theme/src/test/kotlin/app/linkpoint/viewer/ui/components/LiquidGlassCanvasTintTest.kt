package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [resolveLiquidGlassCanvasTint] and [resolveLiquidGlassCanvasTokens].
 */
class LiquidGlassCanvasTintTest {

    private fun canvasEnvelope(
        tint: Color,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float,
    ): List<Color> {
        val plainOverBlack = tint.compositeOver(ColorContrast.BLACK)
        val plainOverWhite = tint.compositeOver(ColorContrast.WHITE)
        val specular = highlight.copy(alpha = if (isLight) 0.18f else 0.06f)
        return ColorContrast.liquidGlassCompositeEnvelope(tint, highlight, isLight, refractionStrength) +
            listOf(
                plainOverBlack,
                plainOverWhite,
                specular.compositeOver(plainOverBlack),
                specular.compositeOver(plainOverWhite),
            )
    }

    @Test
    fun defaultWcagAaContrastCalibratesLowOpacityDarkAndLightCanvasTints() {
        val cases = listOf(
            Triple(ColorContrast.BLACK, ColorContrast.WHITE, false),
            Triple(ColorContrast.WHITE, ColorContrast.BLACK, true),
        )
        for ((baseTint, highlight, isLight) in cases) {
            val ink = if (isLight) ColorContrast.BLACK else ColorContrast.WHITE
            val calibrated = resolveLiquidGlassCanvasTint(
                baseTint = baseTint,
                alpha = 0.56f,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            val envelope = canvasEnvelope(
                tint = calibrated,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            for (bg in envelope) {
                val ratio = ColorContrast.contrastRatio(ink, bg)
                assertTrue(
                    "isLight=$isLight default AA contrast $ratio < ${ColorContrast.WCAG_AA_TEXT}",
                    ratio >= ColorContrast.WCAG_AA_TEXT - 0.01,
                )
            }
        }
    }

    @Test
    fun elevatedHighContrastFloorCalibratesLightAndDarkCanvasTints() {
        val cases = listOf(
            Triple(Color(0xFF20242C), ColorContrast.WHITE, false),
            Triple(Color(0xFFE6EAF0), ColorContrast.WHITE, true),
        )
        for ((baseTint, highlight, isLight) in cases) {
            val ink = if (isLight) ColorContrast.BLACK else ColorContrast.WHITE
            val standardTint = resolveLiquidGlassCanvasTint(
                baseTint = baseTint,
                alpha = 0.56f,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                minTextContrast = ColorContrast.WCAG_AA_TEXT,
            )
            val highContrastTint = resolveLiquidGlassCanvasTint(
                baseTint = baseTint,
                alpha = 0.56f,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                minTextContrast = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )

            val envelope = canvasEnvelope(
                tint = highContrastTint,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            for (bg in envelope) {
                val ratio = ColorContrast.contrastRatio(ink, bg)
                assertTrue(
                    "isLight=$isLight high-contrast ratio $ratio < ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}",
                    ratio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - 0.01,
                )
            }
            assertTrue(
                "isLight=$isLight high-contrast alpha ${highContrastTint.alpha} should be >= standard ${standardTint.alpha}",
                highContrastTint.alpha >= standardTint.alpha,
            )
        }
    }

    @Test
    fun resolveLiquidGlassCanvasTokensMeetsTextAndChromeFloorsInStandardDisabledAndHighContrastModes() {
        val pack = LayoutPacks.LIQUID_GLASS
        var testedLight = false
        var testedDark = false

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = false)
            if (extra.isLight) {
                if (testedLight) continue
                testedLight = true
            } else {
                if (testedDark) continue
                testedDark = true
            }

            val standardLook = LookResolver.resolve(pack, cs, extra, highContrast = false)
            val frostedTokens = resolveLiquidGlassCanvasTokens(
                baseTint = cs.surface,
                look = standardLook,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            assertTrue("${palette.key}: expected glassEnabled=true", frostedTokens.glassEnabled)
            val ink = if (frostedTokens.isLight) ColorContrast.BLACK else ColorContrast.WHITE
            for (bg in frostedTokens.compositeEnvelope) {
                val textRatio = ColorContrast.contrastRatio(ink, bg)
                assertTrue(
                    "${palette.key}: frosted text contrast $textRatio < ${standardLook.textFloor}",
                    textRatio >= standardLook.textFloor - 0.01,
                )
                val rimRatio = ColorContrast.contrastRatio(frostedTokens.rimBorderColor, bg)
                assertTrue(
                    "${palette.key}: frosted rim contrast $rimRatio < ${standardLook.chromeFloor}",
                    rimRatio >= standardLook.chromeFloor - 0.01,
                )
            }

            val disabledTokens = resolveLiquidGlassCanvasTokens(
                baseTint = cs.surface,
                look = standardLook,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = false,
            )
            assertFalse("${palette.key}: expected glassEnabled=false", disabledTokens.glassEnabled)
            assertEquals(1f, disabledTokens.fillTint.alpha, 0.0001f)
            assertTrue(
                ColorContrast.contrastRatio(disabledTokens.rimBorderColor, disabledTokens.fillTint) >=
                    standardLook.chromeFloor - 0.01,
            )

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
            val hcTokens = resolveLiquidGlassCanvasTokens(
                baseTint = hcCs.surface,
                look = hcLook,
                colorScheme = hcCs,
                extraColors = hcExtra,
                glassEnabled = true,
            )
            assertFalse("${palette.key}: high-contrast should collapse glassEnabled to false", hcTokens.glassEnabled)
            assertEquals(1f, hcTokens.fillTint.alpha, 0.0001f)
            assertTrue(
                "${palette.key}: high-contrast rim contrast should meet ${hcLook.chromeFloor}",
                ColorContrast.contrastRatio(hcTokens.rimBorderColor, hcTokens.fillTint) >= hcLook.chromeFloor - 0.01,
            )

            if (testedLight && testedDark) break
        }

        assertTrue("Expected at least one light palette", testedLight)
        assertTrue("Expected at least one dark palette", testedDark)
    }
}
