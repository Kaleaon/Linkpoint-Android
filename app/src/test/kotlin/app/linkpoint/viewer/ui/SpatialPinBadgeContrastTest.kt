package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.1 SC 1.4.11 (3.0:1 non-text contrast) unit tests for
 * [resolveSpatialPinBadgeAccentColor] across light `aero` and dark `aero_aurora` / `aurora`
 * sheet and card surfaces under both unglossed and Frutiger Aero glossed rendering.
 */
class SpatialPinBadgeContrastTest {

    private val aeroPack = LayoutPacks.FRUTIGER_AERO

    @Test
    fun allSpatialPinPresetsMeetWcagAaChromeOnLightAeroSheetAndCardSurfaces() {
        val palette = Palettes.byKey("aero")
        val cs = buildLinkpointColorScheme(palette, aeroPack)
        val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
        val look = LookResolver.resolve(aeroPack, cs, extra)
        val highlight = ColorContrast.specularHighlightFor(cs)
        val surfaces = listOf(
            "sheet.surfaceContainerHigh" to cs.surfaceContainerHigh,
            "card.cardSurface" to look.cardSurface,
        )

        val failures = mutableListOf<String>()
        for (pinColor in SpatialPinColor.entries) {
            for ((surfaceName, surface) in surfaces) {
                for (isGloss in listOf(false, true)) {
                    val resolved = resolveSpatialPinBadgeAccentColor(
                        pinColor = pinColor,
                        containerSurface = surface,
                        colorScheme = cs,
                        isGloss = isGloss,
                    )
                    assertNotEquals(
                        "Expected light aero to calibrate ${pinColor.name} on $surfaceName (isGloss=$isGloss)",
                        Color(pinColor.argb),
                        resolved,
                    )

                    val checkedSurfaces = if (isGloss) {
                        listOf(
                            "unglossed" to surface.copy(alpha = 1f),
                            "glossed" to ColorContrast.aeroGlossCompositedSurface(surface, highlight),
                        )
                    } else {
                        listOf("unglossed" to surface.copy(alpha = 1f))
                    }

                    for ((mode, containerBg) in checkedSurfaces) {
                        val borderRatio = ColorContrast.contrastRatio(resolved, containerBg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "${pinColor.name} $surfaceName.$mode border: $borderRatio < 3.0"
                        }

                        val tintedFill = ColorContrast.blend(containerBg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                        val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                        if (iconRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "${pinColor.name} $surfaceName.$mode icon-on-18%-fill: $iconRatio < 3.0"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Light aero spatial pin badge contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun darkAeroAuroraAndAuroraPresetsRemainUnchangedAndMeetWcagAaChrome() {
        val darkKeys = listOf("aero_aurora", "aurora")
        val failures = mutableListOf<String>()

        for (paletteKey in darkKeys) {
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
            val look = LookResolver.resolve(aeroPack, cs, extra)
            val highlight = ColorContrast.specularHighlightFor(cs)
            val surfaces = listOf(
                "sheet.surfaceContainerHigh" to cs.surfaceContainerHigh,
                "card.cardSurface" to look.cardSurface,
            )

            for (pinColor in SpatialPinColor.entries) {
                val raw = Color(pinColor.argb)
                for ((surfaceName, surface) in surfaces) {
                    for (isGloss in listOf(false, true)) {
                        val resolved = resolveSpatialPinBadgeAccentColor(
                            pinColor = pinColor,
                            containerSurface = surface,
                            colorScheme = cs,
                            isGloss = isGloss,
                        )
                        assertEquals(
                            "Dark palette '$paletteKey' must keep ${pinColor.name} unchanged on $surfaceName (isGloss=$isGloss)",
                            raw,
                            resolved,
                        )

                        val checkedSurfaces = if (isGloss) {
                            listOf(
                                "unglossed" to surface.copy(alpha = 1f),
                                "glossed" to ColorContrast.aeroGlossCompositedSurface(surface, highlight),
                            )
                        } else {
                            listOf("unglossed" to surface.copy(alpha = 1f))
                        }

                        for ((mode, containerBg) in checkedSurfaces) {
                            val borderRatio = ColorContrast.contrastRatio(resolved, containerBg)
                            if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                                failures += "$paletteKey ${pinColor.name} $surfaceName.$mode border: $borderRatio < 3.0"
                            }
                            val tintedFill = ColorContrast.blend(containerBg, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
                            val iconRatio = ColorContrast.contrastRatio(resolved, tintedFill)
                            if (iconRatio < ColorContrast.WCAG_AA_CHROME) {
                                failures += "$paletteKey ${pinColor.name} $surfaceName.$mode icon-on-18%-fill: $iconRatio < 3.0"
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Dark palette spatial pin badge contrast failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun transparentCardSurfaceFallsBackToColorSchemeSurface() {
        val palette = Palettes.byKey("aero")
        val cs = buildLinkpointColorScheme(palette, aeroPack)
        val highlight = ColorContrast.specularHighlightFor(cs)

        for (pinColor in SpatialPinColor.entries) {
            for (isGloss in listOf(false, true)) {
                val fromTransparent = resolveSpatialPinBadgeAccentColor(
                    pinColor = pinColor,
                    containerSurface = Color.Transparent,
                    colorScheme = cs,
                    isGloss = isGloss,
                )
                val fromSurface = resolveSpatialPinBadgeAccentColor(
                    pinColor = pinColor,
                    containerSurface = cs.surface,
                    colorScheme = cs,
                    isGloss = isGloss,
                )
                assertEquals(
                    "Color.Transparent must match cs.surface fallback for ${pinColor.name} (isGloss=$isGloss)",
                    fromSurface,
                    fromTransparent,
                )

                val baseBg = cs.surface.copy(alpha = 1f)
                assertTrue(
                    "Fallback border contrast must meet 3.0:1 for ${pinColor.name}",
                    ColorContrast.contrastRatio(fromTransparent, baseBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                val fillBg = ColorContrast.blend(baseBg, fromTransparent, SPATIAL_PIN_BADGE_FILL_ALPHA)
                assertTrue(
                    "Fallback icon contrast must meet 3.0:1 for ${pinColor.name}",
                    ColorContrast.contrastRatio(fromTransparent, fillBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (isGloss) {
                    val glossBg = ColorContrast.aeroGlossCompositedSurface(baseBg, highlight)
                    assertTrue(
                        "Fallback glossed border contrast must meet 3.0:1 for ${pinColor.name}",
                        ColorContrast.contrastRatio(fromTransparent, glossBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    val glossFillBg = ColorContrast.blend(glossBg, fromTransparent, SPATIAL_PIN_BADGE_FILL_ALPHA)
                    assertTrue(
                        "Fallback glossed icon contrast must meet 3.0:1 for ${pinColor.name}",
                        ColorContrast.contrastRatio(fromTransparent, glossFillBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }
}
