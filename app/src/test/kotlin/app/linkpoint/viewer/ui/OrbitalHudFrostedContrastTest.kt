package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast verification for Orbital HUD chrome tokens across all 64 canonical
 * palettes in both frosted (`glassEnabled = true`) and opaque (`glassEnabled = false`) modes.
 */
class OrbitalHudFrostedContrastTest {

    private companion object {
        const val ORBITAL_GLASS_ALPHA = 0.82f
        const val ORBITAL_GLASS_REFRACTION = 0.95f
        const val CONTRAST_EPSILON = 0.01
    }

    private fun orbitalFrostedEnvelope(
        baseSurface: Color,
        highlight: Color,
        isLight: Boolean,
    ): List<Color> {
        val tint = ColorContrast.resolveLiquidGlassTint(
            baseTint = baseSurface,
            alpha = ORBITAL_GLASS_ALPHA,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ORBITAL_GLASS_REFRACTION,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ORBITAL_GLASS_REFRACTION,
        )
    }

    private fun assertMinContrast(
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1",
            ratio >= minRatio - CONTRAST_EPSILON,
        )
    }

    @Test
    fun orbitalCanopySubtitleColor_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("stargate_atlantis", "metro_magenta", "bauhaus")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)

            val singleArgOpaque = resolveOrbitalCanopySubtitleColor(scheme)
            val explicitOpaque = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = false,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(
                "${palette.key} single-arg resolveOrbitalCanopySubtitleColor must match glassEnabled=false",
                singleArgOpaque,
                explicitOpaque,
            )
            assertMinContrast(
                "${palette.key} opaque canopy subtitle vs surfaceContainerHigh",
                singleArgOpaque,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )

            val frostedSubtitle = resolveOrbitalCanopySubtitleColor(
                colorScheme = scheme,
                glassEnabled = true,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val envelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals(4, envelope.size)
            assertMinContrast(
                "${palette.key} frosted canopy subtitle vs opaque surfaceContainerHigh",
                frostedSubtitle,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_TEXT,
            )
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted canopy subtitle vs envelope[$idx]",
                    frostedSubtitle,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalHudFrostedLookTokens_meetWcagAaTextAndChromeContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf("emerald", "cobalt", "stargate_atlantis")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val capsuleEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainerHigh,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val railEnvelope = orbitalFrostedEnvelope(
                baseSurface = scheme.surfaceContainer,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            val railPillOverlay = scheme.surfaceContainerHigh.copy(alpha = 0.6f)
            val accentBorder = resolveOrbitalCapsuleBorderColor(scheme)

            // Canopy title (liquidGlassForeground) >= 4.5:1 over frosted canopy envelope
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted canopy title vs canopy envelope[$idx]",
                    look.liquidGlassForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Inactive dock & rail tabs (liquidGlassSecondaryForeground) >= 4.5:1
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive dock tab vs dock envelope[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                val compositedRailPill = ColorContrast.compositeOver(railPillOverlay, bg)
                assertMinContrast(
                    "${palette.key} frosted inactive rail tab vs rail pill envelope[$idx]",
                    look.liquidGlassSecondaryForeground,
                    compositedRailPill,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Inactive nav pill borders (liquidGlassRimBorder) >= 3.0:1
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive dock pill border vs dock envelope[$idx]",
                    look.liquidGlassRimBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} frosted inactive rail pill border vs rail envelope[$idx]",
                    look.liquidGlassRimBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Active nav pill & capsule border (resolveOrbitalCapsuleBorderColor) >= 3.0:1
            assertMinContrast(
                "${palette.key} active pill border vs surfaceContainerHigh",
                accentBorder,
                scheme.surfaceContainerHigh,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} active pill border vs background",
                accentBorder,
                scheme.background,
                ColorContrast.WCAG_AA_CHROME,
            )
            capsuleEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} active dock pill border vs dock envelope[$idx]",
                    accentBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }
            railEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} active rail pill border vs rail envelope[$idx]",
                    accentBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalSnackbarStyle_meetsWcagAaInFrostedAndOpaqueModesAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val auditRegressionPalettes = setOf(
            "retro_os",
            "metro_zune",
            "liquid_glass_dark",
            "liquid_glass",
            "metro_magenta",
            "lcars_picard",
            "aurora",
        )
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra)
            val style = resolveLinkpointSnackbarStyle(look, scheme)

            val opaqueContainer = style.containerColor.copy(alpha = 1f)
            val isLightBackdrop = ColorContrast.relativeLuminance(opaqueContainer) >= 0.35
            val highlight = ColorContrast.defaultLiquidGlassHighlight(scheme.onSurface, isLightBackdrop)
            val frostedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = opaqueContainer,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            val envelope = ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedTint,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            )
            assertEquals(4, envelope.size)

            // Opaque inverseSurface contrast
            assertMinContrast(
                "${palette.key} snackbar message vs opaque inverseSurface",
                style.contentColor,
                style.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} snackbar action vs opaque inverseSurface",
                style.actionContentColor,
                style.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )

            // Frosted composite envelope contrast
            envelope.forEachIndexed { idx, bg ->
                assertMinContrast(
                    "${palette.key} snackbar message vs frosted envelope[$idx]",
                    style.contentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} snackbar action vs frosted envelope[$idx]",
                    style.actionContentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Border contrast (when present) against opaque container and frosted envelope
            val borderColor = (style.border?.brush as? SolidColor)?.value
            if (borderColor != null) {
                assertMinContrast(
                    "${palette.key} snackbar border vs opaque inverseSurface",
                    borderColor,
                    style.containerColor,
                    ColorContrast.WCAG_AA_CHROME,
                )
                envelope.forEachIndexed { idx, bg ->
                    assertMinContrast(
                        "${palette.key} snackbar border vs frosted envelope[$idx]",
                        borderColor,
                        bg,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            if (palette.key in auditRegressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(auditRegressionPalettes.size, checkedRegressions)
    }
}
