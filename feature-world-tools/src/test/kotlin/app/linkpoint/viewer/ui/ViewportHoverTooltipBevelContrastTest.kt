package app.linkpoint.viewer.ui

import app.linkpoint.core.TimedUnitTest
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies [resolveTooltipSharpBevel3DColors] propagates `hostSurfaces` and `bevelHighContrast`
 * into `resolveBevel3DColors` so sharp-bevel tooltip edges meet WCAG chrome contrast floors
 * in both standard (`>= 3.0:1`) and high-contrast (`>= 4.5:1`) modes.
 */
class ViewportHoverTooltipBevelContrastTest : TimedUnitTest() {

    private val sharpBevelPacks = listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)
    private val representativePalettes = listOf(
        Palettes.byKey("daylight"),
        Palettes.byKey("win95_classic"),
        Palettes.byKey("vaporwave"),
        Palettes.byKey("midnight"),
        Palettes.byKey("ink"),
    ).distinctBy { it.key }

    @Test
    fun sharpBevelTooltipColorsCalibrateOuterEdgeAgainstHostSurfaceInNormalAndHighContrast() {
        val failures = mutableListOf<String>()

        for (pack in sharpBevelPacks) {
            for (palette in representativePalettes) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val style = resolveViewportHoverTooltipFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                    )

                    assertTrue("${pack.key}/${palette.key} must enable sharp bevel 3D", style.useSharpBevel3D)
                    assertEquals(
                        "${pack.key}/${palette.key} bevelHighContrast must mirror look.highContrast",
                        highContrast,
                        style.bevelHighContrast,
                    )

                    val bevelColors = resolveTooltipSharpBevel3DColors(style)
                    val expectedBevelColors = app.linkpoint.viewer.ui.components.resolveBevel3DColors(
                        isLight = style.bevelIsLight,
                        specularHighlight = style.bevelHighlight,
                        surfaceBright = style.bevelSurfaceBright,
                        scrim = style.bevelShadow,
                        hostSurfaces = listOf(style.fillColor.copy(alpha = 1f)),
                        highContrast = style.bevelHighContrast,
                    )
                    assertEquals(
                        "${pack.key}/${palette.key}(hc=$highContrast) must propagate hostSurfaces and bevelHighContrast",
                        expectedBevelColors,
                        bevelColors,
                    )

                    val hostSurface = style.fillColor.copy(alpha = 1f)
                    val calibratedEdge = if (style.bevelIsLight) bevelColors.outerDark else bevelColors.outerLight
                    val compositedEdge = ColorContrast.compositeOver(calibratedEdge, hostSurface)
                    val expectedFloor = ColorContrast.chromeFloor(highContrast)
                    val ratio = ColorContrast.contrastRatio(compositedEdge, hostSurface)
                    val tag = "${pack.key}/${palette.key}(hc=$highContrast, light=${style.bevelIsLight})"

                    // Allow small 8-bit ARGB quantization margin from ColorContrast.resolveInteractiveBorderColor.
                    if (ratio < expectedFloor - 0.05) {
                        failures += "$tag: outer bevel contrast ${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "Tooltip sharp bevel contrast calibration failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
