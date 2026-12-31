package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/**
 * Pure-JVM 64-palette contract tests for [resolveBevel3DColors], [bevel3DHostSurfaceEnvelope],
 * [resolveBevel3DStrokeWidth], and [resolveCircularSunkenBevelStrokeWidth].
 */
class Bevel3DColorContrastContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun winampClassicStandardModeMeetsWcagChromeFloorOnAllSurfaceTiers() {
        val palette = Palettes.byKey("winamp_classic")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, cs)
        assertTrue("Expected winamp_classic to be a dark palette", !lp.isLight)

        val resolved = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
            hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
            highContrast = false,
        )

        val surfaceTiers = listOf(
            "bg" to cs.background,
            "surfaceContainerLow" to cs.surfaceContainerLow,
            "surfaceContainer" to cs.surfaceContainer,
            "surface" to cs.surface,
            "surfaceContainerHigh" to cs.surfaceContainerHigh,
            "surfaceContainerHighest" to cs.surfaceContainerHighest,
        )
        for ((tier, bg) in surfaceTiers) {
            val compositedLight = resolved.outerLight.compositeOver(bg)
            val compositedDark = resolved.outerDark.compositeOver(bg)
            val ratio = ColorContrast.contrastRatio(compositedLight, bg)
            assertTrue(
                "winamp_classic outerLight on $tier must be >= 3.0:1, got ${String.format(Locale.ROOT, "%.2f", ratio)}:1",
                ratio >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )
            assertTrue(
                "winamp_classic outerLight must stay brighter than $tier",
                ColorContrast.relativeLuminance(compositedLight) > ColorContrast.relativeLuminance(bg),
            )
            assertTrue(
                "winamp_classic outerDark must stay darker than $tier",
                ColorContrast.relativeLuminance(compositedDark) < ColorContrast.relativeLuminance(bg),
            )
        }
    }

    @Test
    fun resolveBevel3DColorsMeetsChromeFloorAcrossAll64PalettesAndSurfaceTiers() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, cs, highContrast = highContrast)
                val resolved = resolveBevel3DColors(
                    isLight = lp.isLight,
                    specularHighlight = lp.specularHighlight,
                    surfaceBright = cs.surfaceBright,
                    scrim = cs.scrim,
                    hostSurfaces = bevel3DHostSurfaceEnvelope(cs),
                    highContrast = highContrast,
                )
                val minFloor = ColorContrast.chromeFloor(highContrast)
                val contrastBearingEdge = if (lp.isLight) resolved.outerDark else resolved.outerLight
                val edgeName = if (lp.isLight) "outerDark" else "outerLight"
                val tiers = listOf(
                    "background" to cs.background,
                    "surfaceContainerLow" to cs.surfaceContainerLow,
                    "surfaceContainer" to cs.surfaceContainer,
                    "surface" to cs.surface,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    "surfaceContainerHighest" to cs.surfaceContainerHighest,
                )
                for ((tierName, bg) in tiers) {
                    val ratio = ColorContrast.compositedContrastRatio(contrastBearingEdge, bg)
                    if (ratio < minFloor - epsilon) {
                        failures += "${palette.key}(light=${lp.isLight},hc=$highContrast) $edgeName on $tierName = " +
                            "${String.format(Locale.ROOT, "%.2f", ratio)}:1 < $minFloor:1"
                    }
                }
            }
        }

        assertTrue(
            "resolveBevel3DColors contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun compliantPalettesAndExplicitOverridesRemainUnchanged() {
        // Light theme (retro_os) in standard mode preserves legacy specular & scrim defaults.
        val retroPalette = Palettes.byKey("retro_os")
        val retroCs = buildLinkpointColorScheme(retroPalette, LayoutPacks.WIN95)
        val retroLp = buildLinkpointExtraColors(retroPalette, LayoutPacks.WIN95, retroCs)
        val retroResolved = resolveBevel3DColors(
            isLight = retroLp.isLight,
            specularHighlight = retroLp.specularHighlight,
            surfaceBright = retroCs.surfaceBright,
            scrim = retroCs.scrim,
            hostSurfaces = bevel3DHostSurfaceEnvelope(retroCs),
            highContrast = false,
        )
        assertEquals(retroLp.specularHighlight.copy(alpha = 0.72f), retroResolved.outerLight)
        assertEquals(retroCs.scrim.copy(alpha = 0.58f), retroResolved.outerDark)

        // Already-compliant dark bevel remains unchanged in standard mode.
        val compliantSurface = Color(0xFF0E121A)
        val compliantSurfaceBright = Color(0xFF8A96A8)
        val compliantSpecular = ColorContrast.WHITE
        val compliantScrim = ColorContrast.BLACK
        val rawCompliantOuterLight = ColorContrast.blend(compliantSurfaceBright, compliantSpecular, 0.35f).copy(alpha = 0.72f)
        assertTrue(
            "Precondition: synthetic dark outerLight must already meet 3.0:1",
            ColorContrast.compositedContrastRatio(rawCompliantOuterLight, compliantSurface) >= ColorContrast.WCAG_AA_CHROME,
        )
        val uncalibrated = resolveBevel3DColors(
            isLight = false,
            specularHighlight = compliantSpecular,
            surfaceBright = compliantSurfaceBright,
            scrim = compliantScrim,
        )
        val calibrated = resolveBevel3DColors(
            isLight = false,
            specularHighlight = compliantSpecular,
            surfaceBright = compliantSurfaceBright,
            scrim = compliantScrim,
            hostSurfaces = listOf(compliantSurface),
            highContrast = false,
        )
        assertEquals(uncalibrated, calibrated)

        // Explicit caller overrides take precedence even with hostSurfaces and highContrast = true.
        val customLight = Color(0xFF11AA22)
        val customDark = Color(0xFF223344)
        val overrideResolved = resolveBevel3DColors(
            isLight = false,
            specularHighlight = compliantSpecular,
            surfaceBright = compliantSurfaceBright,
            scrim = compliantScrim,
            lightEdge = customLight,
            darkEdge = customDark,
            hostSurfaces = listOf(compliantSurface),
            highContrast = true,
        )
        assertEquals(customLight, overrideResolved.outerLight)
        assertEquals(customDark, overrideResolved.outerDark)
    }

    @Test
    fun bevel3DStrokeWidthHelpersEnforce2DpHighContrastFloorAndPreserveStandardWidths() {
        assertEquals(0.dp, resolveBevel3DStrokeWidth(0.dp, highContrast = false))
        assertEquals(0.dp, resolveBevel3DStrokeWidth(0.dp, highContrast = true))
        assertEquals(1.dp, resolveBevel3DStrokeWidth(1.dp, highContrast = false))
        assertEquals(2.dp, resolveBevel3DStrokeWidth(1.dp, highContrast = true))
        assertEquals(2.dp, resolveBevel3DStrokeWidth(1.5.dp, highContrast = true))
        assertEquals(3.dp, resolveBevel3DStrokeWidth(3.dp, highContrast = true))

        assertEquals(0.dp, resolveCircularSunkenBevelStrokeWidth(0.dp, highContrast = true))
        assertEquals(1.dp, resolveCircularSunkenBevelStrokeWidth(1.dp, highContrast = false))
        assertEquals(1.5.dp, resolveCircularSunkenBevelStrokeWidth(2.dp, highContrast = false))
        assertEquals(2.dp, resolveCircularSunkenBevelStrokeWidth(1.dp, highContrast = true))
        assertEquals(2.dp, resolveCircularSunkenBevelStrokeWidth(1.5.dp, highContrast = true))
        assertEquals(2.dp, resolveCircularSunkenBevelStrokeWidth(2.dp, highContrast = true))
    }

    @Test
    fun invertedPolarityBevelUsesInverseSurfaceEnvelopeAndPreservesHighlightPolarity() {
        val retroPalette = Palettes.byKey("retro_os")
        val retroCs = buildLinkpointColorScheme(retroPalette, LayoutPacks.WIN95)
        val retroLp = buildLinkpointExtraColors(retroPalette, LayoutPacks.WIN95, retroCs)
        assertTrue("Expected retro_os to be a light palette", retroLp.isLight)
        assertTrue(
            "Expected retro_os inverseSurface to be dark",
            !ColorContrast.isLightSurface(retroCs.inverseSurface),
        )

        val invertedEnvelope = bevel3DHostSurfaceEnvelope(
            colorScheme = retroCs,
            isLight = false,
            themeIsLight = retroLp.isLight,
        )
        assertEquals(listOf(retroCs.inverseSurface), invertedEnvelope)

        for (highContrast in listOf(false, true)) {
            val resolved = resolveBevel3DColors(
                isLight = false,
                specularHighlight = retroLp.specularHighlight,
                surfaceBright = retroCs.surfaceBright,
                scrim = retroCs.scrim,
                hostSurfaces = invertedEnvelope,
                highContrast = highContrast,
            )
            val compositedLight = resolved.outerLight.compositeOver(retroCs.inverseSurface)
            assertTrue(
                "Inverted dark bevel outerLight must remain brighter than inverseSurface (hc=$highContrast)",
                ColorContrast.relativeLuminance(compositedLight) >
                    ColorContrast.relativeLuminance(retroCs.inverseSurface),
            )
            val ratio = ColorContrast.contrastRatio(compositedLight, retroCs.inverseSurface)
            val floor = ColorContrast.chromeFloor(highContrast)
            assertTrue(
                "Inverted dark bevel outerLight must meet $floor:1 on inverseSurface, got $ratio:1",
                ratio >= floor - 0.01,
            )
        }
    }
}
