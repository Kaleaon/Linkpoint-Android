package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacAquaGelTest {

    private val baseRgb = Color(red = 0.16f, green = 0.48f, blue = 0.92f, alpha = 1.0f)
    private val highlight = Color.White
    private val alphaTolerance = 1f / 255f

    @Test
    fun opaqueBaseWithGlassEnabledPreservesExactReferenceAlphas() {
        val palette = macAquaGelColorStops(
            base = baseRgb,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(3, palette.bodyStops.size)
        assertEquals(0.0f, palette.bodyStops[0].first, 1e-6f)
        assertEquals(0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(0.55f, palette.bodyStops[1].first, 1e-6f)
        assertEquals(1.0f, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(1.0f, palette.bodyStops[2].first, 1e-6f)
        assertEquals(0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(2, palette.specularStops.size)
        assertEquals(0.46f, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f, palette.specularStops[1].alpha, alphaTolerance)

        assertEquals(2, palette.bottomBounceStops.size)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun nearOpaqueDockAlphaScalesAllStopsProportionally() {
        val base = baseRgb.copy(alpha = 0.92f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun disabledChipAlphaScalesAllStopsWithoutClobberingAlpha() {
        val base = baseRgb.copy(alpha = 0.38f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        assertEquals(base.alpha * 0.96f, palette.bodyStops[0].second.alpha, alphaTolerance)
        assertEquals(base.alpha, palette.bodyStops[1].second.alpha, alphaTolerance)
        assertEquals(base.alpha * 0.88f, palette.bodyStops[2].second.alpha, alphaTolerance)

        assertEquals(0.46f * base.alpha, palette.specularStops[0].alpha, alphaTolerance)
        assertEquals(0.04f * base.alpha, palette.specularStops[1].alpha, alphaTolerance)
        assertEquals(0.0f, palette.bottomBounceStops[0].alpha, 1e-6f)
        assertEquals(0.18f * base.alpha, palette.bottomBounceStops[1].alpha, alphaTolerance)
    }

    @Test
    fun zeroAlphaBaseResolvesEveryStopAndHighlightToZero() {
        val base = baseRgb.copy(alpha = 0.0f)
        val palette = macAquaGelColorStops(
            base = base,
            highlight = highlight,
            glassEnabled = true,
        )

        assertNull(palette.flatFillColor)
        for ((_, color) in palette.bodyStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.specularStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
        for (color in palette.bottomBounceStops) {
            assertEquals(0.0f, color.alpha, 1e-6f)
        }
    }

    @Test
    fun glassDisabledReturnsFlatBaseFillAndOmitsSpecularHighlights() {
        for (alpha in listOf(1.0f, 0.92f, 0.38f, 0.0f)) {
            val base = baseRgb.copy(alpha = alpha)
            val palette = macAquaGelColorStops(
                base = base,
                highlight = highlight,
                glassEnabled = false,
            )

            assertEquals(base, palette.flatFillColor)
            assertTrue(palette.bodyStops.isEmpty())
            assertTrue(palette.specularStops.isEmpty())
            assertTrue(palette.bottomBounceStops.isEmpty())
        }
    }

    @Test
    fun resolveMacAquaButtonGelStyleAttenuatesLightContainersAndDeepensWhenPressedAcrossAllPalettes() {
        val aqua = LayoutPacks.MAC_AQUA
        var sawLightContainer = false
        var sawDarkContainer = false

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)

            val variants = listOf(
                Triple("PRIMARY", look.primaryButtonContainer, look.primaryButtonContent),
                Triple("TONAL", look.tonalButtonContainer, look.tonalButtonContent),
            )

            for ((label, containerColor, contentColor) in variants) {
                val unpressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    pressed = false,
                )
                val pressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    pressed = true,
                )

                assertEquals(
                    "Default Aqua button gel corner radius must be 999.dp (${palette.key} $label)",
                    999.dp,
                    unpressed.cornerRadius,
                )
                assertEquals(
                    "Pressed Aqua button gel corner radius must match 999.dp (${palette.key} $label)",
                    999.dp,
                    pressed.cornerRadius,
                )

                val containerLum = ColorContrast.relativeLuminance(containerColor)
                if (containerLum >= 0.45) {
                    sawLightContainer = true
                    assertTrue(
                        "Light $label container (${palette.key}) must attenuate specular highlight alpha",
                        unpressed.highlight.alpha < lp.specularHighlight.alpha,
                    )
                    assertNotEquals(
                        "Light $label container (${palette.key}) must ground gel base",
                        containerColor,
                        unpressed.base,
                    )
                    assertTrue(
                        "Grounded light $label container (${palette.key}) must lower luminance",
                        ColorContrast.relativeLuminance(unpressed.base) < containerLum,
                    )
                } else {
                    sawDarkContainer = true
                    assertEquals(
                        "Non-light $label container (${palette.key}) preserves unpressed specular highlight",
                        lp.specularHighlight.alpha,
                        unpressed.highlight.alpha,
                        alphaTolerance,
                    )
                    assertEquals(
                        "Non-light $label container (${palette.key}) preserves unpressed gel base",
                        containerColor,
                        unpressed.base,
                    )
                }

                // Pressed feedback deepens gel base and softens specular highlight.
                assertTrue(
                    "Pressed $label (${palette.key}) must soften specular highlight alpha",
                    pressed.highlight.alpha < unpressed.highlight.alpha,
                )
                if (ColorContrast.relativeLuminance(unpressed.base) > 0.001) {
                    assertTrue(
                        "Pressed $label (${palette.key}) must deepen gel base luminance",
                        ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base),
                    )
                }

                // WCAG 2.2 AA contrast check against resolved content color (mirroring ThemedButton).
                val unpressedFg = ColorContrast.bestOnColor(
                    container = unpressed.base.copy(alpha = 1f),
                    preferred = contentColor,
                    alternate = cs.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                val pressedFg = ColorContrast.bestOnColor(
                    container = pressed.base.copy(alpha = 1f),
                    preferred = contentColor,
                    alternate = cs.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.base) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast",
                    ColorContrast.contrastRatio(pressedFg, pressed.base) >= ColorContrast.WCAG_AA_TEXT,
                )

                // Reduced glass effects fallback produces a flat fill matching the resolved gel base.
                val flatPalette = macAquaGelColorStops(
                    base = unpressed.base,
                    highlight = unpressed.highlight,
                    glassEnabled = false,
                )
                assertEquals(unpressed.base, flatPalette.flatFillColor)
                assertTrue(flatPalette.specularStops.isEmpty())
            }
        }

        assertTrue("Expected at least one light button container in Palettes.ALL", sawLightContainer)
        assertTrue("Expected at least one dark button container in Palettes.ALL", sawDarkContainer)
    }

    @Test
    fun resolveMacAquaButtonGelStyleHonorsCustomColorHueAndTranslucentAlpha() {
        val destructiveRed = Color(red = 0.78f, green = 0.16f, blue = 0.18f, alpha = 0.85f)
        val primaryBlue = Color(red = 0.16f, green = 0.48f, blue = 0.92f, alpha = 1.0f)
        val scrim = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)

        val unpressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveRed,
            primary = primaryBlue,
            scrim = scrim,
            specularHighlight = highlight,
            pressed = false,
            cornerRadius = 12.dp,
        )
        val pressed = resolveMacAquaButtonGelStyle(
            containerColor = destructiveRed,
            primary = primaryBlue,
            scrim = scrim,
            specularHighlight = highlight,
            pressed = true,
            cornerRadius = 12.dp,
        )

        assertEquals(destructiveRed, unpressed.base)
        assertEquals(12.dp, unpressed.cornerRadius)
        assertEquals(destructiveRed.alpha, pressed.base.alpha, alphaTolerance)
        assertTrue(ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base))
        assertTrue(pressed.highlight.alpha < unpressed.highlight.alpha)
    }

    @Test
    fun resolveMacAquaButtonGelStyleCoversChipsTabsAndTonalIconButtonsAcrossAllPalettes() {
        val aqua = LayoutPacks.MAC_AQUA
        var sawLightContainer = false
        var sawDarkContainer = false

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aqua)
            val lp = buildLinkpointExtraColors(palette, aqua)
            val look = LookResolver.resolve(aqua, cs, lp)
            val tabRowStyle = resolveThemedTabRowStyle(look)

            val controls = listOf(
                Triple("CHIP_ACTIVE", look.chipActiveContainer, look.chipActiveContent) to 999.dp,
                Triple("TONAL_ICON_BUTTON", cs.secondaryContainer, cs.onSecondaryContainer) to 999.dp,
                Triple("TAB_SELECTED", cs.primaryContainer, tabRowStyle.contentColor) to aqua.navIndicatorRadius.topStart,
            )

            for ((triple, expectedRadius) in controls) {
                val (label, containerColor, preferredContent) = triple
                val unpressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    pressed = false,
                    cornerRadius = expectedRadius,
                )
                val pressed = resolveMacAquaButtonGelStyle(
                    containerColor = containerColor,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    pressed = true,
                    cornerRadius = expectedRadius,
                )

                assertEquals(
                    "$label (${palette.key}) unpressed cornerRadius must match $expectedRadius",
                    expectedRadius,
                    unpressed.cornerRadius,
                )
                assertEquals(
                    "$label (${palette.key}) pressed cornerRadius must match $expectedRadius",
                    expectedRadius,
                    pressed.cornerRadius,
                )

                val containerLum = ColorContrast.relativeLuminance(containerColor)
                if (containerLum >= 0.45) {
                    sawLightContainer = true
                    assertTrue(
                        "Light $label (${palette.key}) must attenuate specular highlight alpha",
                        unpressed.highlight.alpha < lp.specularHighlight.alpha,
                    )
                    assertNotEquals(
                        "Light $label (${palette.key}) must ground gel base",
                        containerColor,
                        unpressed.base,
                    )
                    assertTrue(
                        "Grounded light $label (${palette.key}) must lower luminance",
                        ColorContrast.relativeLuminance(unpressed.base) < containerLum,
                    )
                } else {
                    sawDarkContainer = true
                    assertEquals(
                        "Non-light $label (${palette.key}) preserves unpressed specular highlight",
                        lp.specularHighlight.alpha,
                        unpressed.highlight.alpha,
                        alphaTolerance,
                    )
                    assertEquals(
                        "Non-light $label (${palette.key}) preserves unpressed gel base",
                        containerColor,
                        unpressed.base,
                    )
                }

                assertTrue(
                    "Pressed $label (${palette.key}) must soften specular highlight alpha",
                    pressed.highlight.alpha < unpressed.highlight.alpha,
                )
                if (ColorContrast.relativeLuminance(unpressed.base) > 0.001) {
                    assertTrue(
                        "Pressed $label (${palette.key}) must deepen gel base luminance",
                        ColorContrast.relativeLuminance(pressed.base) < ColorContrast.relativeLuminance(unpressed.base),
                    )
                }

                val unpressedFg = ColorContrast.bestOnColor(
                    container = unpressed.base.copy(alpha = 1f),
                    preferred = preferredContent,
                    alternate = cs.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                val pressedFg = ColorContrast.bestOnColor(
                    container = pressed.base.copy(alpha = 1f),
                    preferred = preferredContent,
                    alternate = cs.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Unpressed $label (${palette.key}) must meet WCAG 2.2 AA contrast",
                    ColorContrast.contrastRatio(unpressedFg, unpressed.base) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "Pressed $label (${palette.key}) must meet WCAG 2.2 AA contrast",
                    ColorContrast.contrastRatio(pressedFg, pressed.base) >= ColorContrast.WCAG_AA_TEXT,
                )

                val flatPalette = macAquaGelColorStops(
                    base = unpressed.base,
                    highlight = unpressed.highlight,
                    glassEnabled = false,
                )
                assertEquals(unpressed.base, flatPalette.flatFillColor)
                assertTrue(flatPalette.bodyStops.isEmpty())
                assertTrue(flatPalette.specularStops.isEmpty())
                assertTrue(flatPalette.bottomBounceStops.isEmpty())
            }
        }

        assertTrue("Expected at least one light control container in Palettes.ALL", sawLightContainer)
        assertTrue("Expected at least one dark control container in Palettes.ALL", sawDarkContainer)
    }
}
