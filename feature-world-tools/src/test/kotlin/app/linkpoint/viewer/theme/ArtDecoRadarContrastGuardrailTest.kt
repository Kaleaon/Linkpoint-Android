package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.resolveArtDecoRadarColors
import app.linkpoint.viewer.ui.resolveSoundRadarContrastColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA non-text (3.0:1) contrast guardrail for
 * Art Deco (`NavChrome.LEFT_RAIL` / `LayoutPacks.RULE_RAIL`) people radar and sound radar chrome
 * across standard, reduced-motion, and high-contrast accessibility modes.
 */
class ArtDecoRadarContrastGuardrailTest {

    @Test
    fun allArtDecoRadarStrokesMeetWcagAaAcrossAll64PalettesAndAccessibilityModes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        assertEquals(NavChrome.LEFT_RAIL, layout.navChrome)
        val modes = listOf(
            Triple("standard", false, false),
            Triple("reducedMotion", true, false),
            Triple("highContrast", false, true),
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val resolved = LookResolver.resolve(layout, cs, extra)

            for ((modeLabel, reducedMotion, highContrast) in modes) {
                val tag = "${palette.key}[$modeLabel]"
                val chromeFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME

                // 1. People radar Art Deco strokes against effective opaque radar backdrop
                val radarBackdrop = if (resolved.tileSurface == Color.Transparent) {
                    resolved.cardContrastSurface
                } else {
                    resolved.tileSurface
                }
                val peopleColors = resolveArtDecoRadarColors(
                    metallic = extra.metallic,
                    primary = cs.primary,
                    secondary = cs.secondary,
                    tertiary = cs.tertiary,
                    okColor = extra.ok,
                    radarSurfaceColor = radarBackdrop,
                    reducedMotion = reducedMotion,
                    highContrast = highContrast,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar crosshair",
                    peopleColors.crosshair,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar outerPerimeter",
                    peopleColors.outerPerimeter,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar innerPerimeter",
                    peopleColors.innerPerimeter,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar cardinalTick",
                    peopleColors.cardinalTick,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar diagonalTick",
                    peopleColors.diagonalTick,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar whisperRing",
                    peopleColors.whisperRing,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar chatRing",
                    peopleColors.chatRing,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )
                checkOpaqueContrast(
                    failures,
                    "$tag people radar shoutRing",
                    peopleColors.shoutRing,
                    radarBackdrop,
                    minRatio = chromeFloor,
                )

                // 2. Sound radar Art Deco dual-layer strokes against guideHalo over black and white 3D backdrops
                val soundColors = resolveSoundRadarContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    reducedMotion = reducedMotion,
                    highContrast = highContrast,
                )
                checkDualLayerBackdropContrast(
                    failures = failures,
                    label = "$tag sound radar artDecoOuterPerimeter",
                    fg = soundColors.artDecoOuterPerimeter,
                    halo = soundColors.artDecoPerimeterHalo,
                    minRatio = chromeFloor,
                )
                checkDualLayerBackdropContrast(
                    failures = failures,
                    label = "$tag sound radar artDecoInnerPerimeter",
                    fg = soundColors.artDecoInnerPerimeter,
                    halo = soundColors.artDecoPerimeterHalo,
                    minRatio = chromeFloor,
                )
                checkDualLayerBackdropContrast(
                    failures = failures,
                    label = "$tag sound radar artDecoCardinalTick",
                    fg = soundColors.artDecoCardinalTick,
                    halo = soundColors.artDecoTickHalo,
                    minRatio = chromeFloor,
                )
                checkDualLayerBackdropContrast(
                    failures = failures,
                    label = "$tag sound radar artDecoDiagonalTick",
                    fg = soundColors.artDecoDiagonalTick,
                    halo = soundColors.artDecoTickHalo,
                    minRatio = chromeFloor,
                )
            }
        }

        assertTrue(
            "Art Deco radar chrome failed WCAG 2.1 AA non-text contrast (3.0:1) across 64 palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun decoPaletteUsesMetallicStyleInStandardModeAndDegradesForAccessibility() {
        val layout = LayoutPacks.RULE_RAIL
        val decoPalette = Palettes.byKey("deco")
        val cs = buildLinkpointColorScheme(decoPalette, layout)
        val extra = buildLinkpointExtraColors(decoPalette, layout)
        val resolved = LookResolver.resolve(layout, cs, extra)
        assertNotNull("deco palette must supply MetallicEffect", extra.metallic)

        val radarBackdrop = if (resolved.tileSurface == Color.Transparent) {
            resolved.cardContrastSurface
        } else {
            resolved.tileSurface
        }
        val standard = resolveArtDecoRadarColors(
            metallic = extra.metallic,
            primary = cs.primary,
            secondary = cs.secondary,
            tertiary = cs.tertiary,
            okColor = extra.ok,
            radarSurfaceColor = radarBackdrop,
            reducedMotion = false,
            highContrast = false,
        )
        assertTrue("Standard mode must enable metallic gradient", standard.metallicStyle.useGradient)

        val reduced = resolveArtDecoRadarColors(
            metallic = extra.metallic,
            primary = cs.primary,
            secondary = cs.secondary,
            tertiary = cs.tertiary,
            okColor = extra.ok,
            radarSurfaceColor = radarBackdrop,
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse("Reduced motion must degrade metallic gradient to solid", reduced.metallicStyle.useGradient)

        val highContrast = resolveArtDecoRadarColors(
            metallic = extra.metallic,
            primary = cs.primary,
            secondary = cs.secondary,
            tertiary = cs.tertiary,
            okColor = extra.ok,
            radarSurfaceColor = radarBackdrop,
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse("High contrast must degrade metallic gradient to solid", highContrast.metallicStyle.useGradient)
    }

    private fun checkOpaqueContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double = ColorContrast.WCAG_AA_CHROME,
    ) {
        if (fg.alpha < 1f) {
            failures += "$label: foreground color must be opaque (alpha=${fg.alpha})"
            return
        }
        val ratio = ColorContrast.contrastRatio(fg, bg.copy(alpha = 1f))
        if (ratio < minRatio) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1"
        }
    }

    private fun checkDualLayerBackdropContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        halo: Color,
        minRatio: Double = ColorContrast.WCAG_AA_CHROME,
    ) {
        if (fg.alpha < 1f) {
            failures += "$label: foreground color must be opaque (alpha=${fg.alpha})"
            return
        }
        for ((backdropName, backdrop) in listOf("black" to Color.Black, "white" to Color.White)) {
            val renderedHalo = ColorContrast.compositeOver(halo, backdrop)
            val renderedFg = ColorContrast.compositeOver(fg, renderedHalo)
            val fgVsHalo = ColorContrast.contrastRatio(renderedFg, renderedHalo)
            if (fgVsHalo < minRatio) {
                failures += "$label over $backdropName (fg vs halo): ${"%.2f".format(fgVsHalo)}:1 < ${"%.1f".format(minRatio)}:1"
            }
            val bestOverBackdrop = maxOf(
                ColorContrast.contrastRatio(renderedFg, backdrop),
                ColorContrast.contrastRatio(renderedHalo, backdrop),
            )
            if (bestOverBackdrop < minRatio) {
                failures += "$label over $backdropName (best vs backdrop): ${"%.2f".format(bestOverBackdrop)}:1 < ${"%.1f".format(minRatio)}:1"
            }
        }
    }
}
