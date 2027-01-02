package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.resolveStandardPeopleRadarColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * Exhaustive 64-palette pure-JVM WCAG 2.1 AA non-text (3.0:1) and High Contrast (4.5:1)
 * contrast guardrail for standard people radar rings ([RadarRingStyle.STANDARD]) and crosshairs
 * ([RadarCrosshairStyle.STANDARD_OUTLINE], [RadarCrosshairStyle.TOP_PIVOT_PRIMARY]) across all
 * 17 affected layout packs.
 */
class StandardRadarContrastGuardrailTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun allStandardRadarStrokesMeetContrastFloorsAcrossAll64PalettesAnd17AffectedPacks() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)

        val standardRingPacks = LayoutPacks.ALL.filter {
            LookResolver.radarChromeProfileFor(it.navChrome).ringStyle == RadarRingStyle.STANDARD
        }
        val standardOutlinePacks = LayoutPacks.ALL.filter {
            LookResolver.radarChromeProfileFor(it.navChrome).crosshairStyle == RadarCrosshairStyle.STANDARD_OUTLINE
        }
        val topPivotPacks = LayoutPacks.ALL.filter {
            LookResolver.radarChromeProfileFor(it.navChrome).crosshairStyle == RadarCrosshairStyle.TOP_PIVOT_PRIMARY
        }
        val affectedPacks = LayoutPacks.ALL.filter { pack ->
            val profile = LookResolver.radarChromeProfileFor(pack.navChrome)
            profile.ringStyle == RadarRingStyle.STANDARD ||
                profile.crosshairStyle == RadarCrosshairStyle.STANDARD_OUTLINE ||
                profile.crosshairStyle == RadarCrosshairStyle.TOP_PIVOT_PRIMARY
        }

        assertEquals(17, standardRingPacks.size)
        assertEquals(16, standardOutlinePacks.size)
        assertEquals(1, topPivotPacks.size)
        assertEquals(NavChrome.TOP_PIVOT, topPivotPacks.single().navChrome)
        assertEquals(17, affectedPacks.size)

        val modes = listOf(
            "standard" to false,
            "highContrast" to true,
        )
        val failures = mutableListOf<String>()

        for (layout in affectedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val resolved = LookResolver.resolve(layout, cs, extra)
                val radarBackdrop = if (resolved.tileSurface == Color.Transparent) {
                    resolved.cardContrastSurface
                } else {
                    resolved.tileSurface
                }

                for ((modeLabel, highContrast) in modes) {
                    val tag = "${layout.key}/${palette.key}[$modeLabel]"
                    val chromeFloor = ColorContrast.chromeFloor(highContrast)
                    val colors = resolveStandardPeopleRadarColors(
                        primary = cs.primary,
                        okColor = extra.ok,
                        tertiary = cs.tertiary,
                        outline = cs.outlineVariant,
                        radarSurfaceColor = radarBackdrop,
                        highContrast = highContrast,
                    )

                    checkOpaqueContrast(failures, "$tag whisperRing", colors.whisperRing, radarBackdrop, chromeFloor)
                    checkOpaqueContrast(failures, "$tag chatRing", colors.chatRing, radarBackdrop, chromeFloor)
                    checkOpaqueContrast(failures, "$tag shoutRing", colors.shoutRing, radarBackdrop, chromeFloor)
                    checkOpaqueContrast(
                        failures,
                        "$tag standardOutlineCrosshair",
                        colors.standardOutlineCrosshair,
                        radarBackdrop,
                        chromeFloor,
                    )
                    checkOpaqueContrast(
                        failures,
                        "$tag topPivotCrosshair",
                        colors.topPivotCrosshair,
                        radarBackdrop,
                        chromeFloor,
                    )
                }
            }
        }

        assertTrue(
            "Standard radar strokes failed WCAG contrast floors across 64 palettes x 17 packs:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun translucentRadarSurfaceNormalizesToOpaqueBackdropBeforeCompositing() {
        val liquidGlassPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.LIQUID_GLASS }
        val palette = Palettes.byKey("liquid_glass_dark")
        val cs = buildLinkpointColorScheme(palette, liquidGlassPack)
        val extra = buildLinkpointExtraColors(palette, liquidGlassPack)
        val opaqueSurface = cs.surface.copy(alpha = 1f)
        val translucentSurface = opaqueSurface.copy(alpha = 0.52f)

        for (highContrast in listOf(false, true)) {
            val fromOpaque = resolveStandardPeopleRadarColors(
                primary = cs.primary,
                okColor = extra.ok,
                tertiary = cs.tertiary,
                outline = cs.outlineVariant,
                radarSurfaceColor = opaqueSurface,
                highContrast = highContrast,
            )
            val fromTranslucent = resolveStandardPeopleRadarColors(
                primary = cs.primary,
                okColor = extra.ok,
                tertiary = cs.tertiary,
                outline = cs.outlineVariant,
                radarSurfaceColor = translucentSurface,
                highContrast = highContrast,
            )
            assertEquals(fromOpaque, fromTranslucent)
            val floor = ColorContrast.chromeFloor(highContrast)
            val strokes = listOf(
                fromTranslucent.whisperRing,
                fromTranslucent.chatRing,
                fromTranslucent.shoutRing,
                fromTranslucent.standardOutlineCrosshair,
                fromTranslucent.topPivotCrosshair,
            )
            for (stroke in strokes) {
                assertEquals(1f, stroke.alpha, 0f)
                assertTrue(ColorContrast.contrastRatio(stroke, opaqueSurface) >= floor)
            }
        }
    }

    @Test
    fun standardModePreservesDimmedHierarchyWhenCompliantAndHighContrastUsesFullAlpha() {
        val blackSurface = Color.Black
        val whiteTint = Color.White

        val standard = resolveStandardPeopleRadarColors(
            primary = whiteTint,
            okColor = whiteTint,
            tertiary = whiteTint,
            outline = whiteTint,
            radarSurfaceColor = blackSurface,
            highContrast = false,
        )
        // White over black at 0.65 and 0.55 alpha already exceeds 3.0:1,
        // so those composited strokes should be preserved without clamping up to pure white.
        assertEquals(ColorContrast.compositeOver(whiteTint.copy(alpha = 0.65f), blackSurface), standard.whisperRing)
        assertEquals(ColorContrast.compositeOver(whiteTint.copy(alpha = 0.55f), blackSurface), standard.chatRing)
        // Lower-alpha strokes (0.45 and 0.40) fall below 3.0:1 after compositing, so they are
        // lifted to the 3.0:1 floor while remaining dimmer than chatRing and whisperRing.
        for (stroke in listOf(standard.shoutRing, standard.standardOutlineCrosshair, standard.topPivotCrosshair)) {
            assertEquals(1f, stroke.alpha, 0f)
            assertTrue(ColorContrast.contrastRatio(stroke, blackSurface) >= ColorContrast.WCAG_AA_CHROME)
            assertTrue(stroke.red < standard.chatRing.red)
        }

        val highContrast = resolveStandardPeopleRadarColors(
            primary = whiteTint,
            okColor = whiteTint,
            tertiary = whiteTint,
            outline = whiteTint,
            radarSurfaceColor = blackSurface,
            highContrast = true,
        )
        assertEquals(whiteTint, highContrast.whisperRing)
        assertEquals(whiteTint, highContrast.chatRing)
        assertEquals(whiteTint, highContrast.shoutRing)
        assertEquals(whiteTint, highContrast.standardOutlineCrosshair)
        assertEquals(whiteTint, highContrast.topPivotCrosshair)
    }

    private fun checkOpaqueContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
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
}
