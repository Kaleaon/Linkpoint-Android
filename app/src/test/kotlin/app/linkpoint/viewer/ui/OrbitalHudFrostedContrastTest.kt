package app.linkpoint.viewer.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint
import app.linkpoint.viewer.ui.components.modalChromeTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM WCAG 2.2 AA contrast verification for Orbital HUD chrome tokens across all 64 canonical
 * palettes in both frosted (`glassEnabled = true`) and opaque (`glassEnabled = false`) modes.
 */
class OrbitalHudFrostedContrastTest {

    private companion object {
        const val ORBITAL_GLASS_ALPHA = 0.82f
        const val ORBITAL_MODAL_GLASS_ALPHA = 0.88f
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
    fun orbitalHudFrostedModalsAndSheets_meetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf(
            "liquid_glass_dark",
            "stargate_atlantis",
            "emerald",
            "aurora",
            "noir",
        )
        val typography = Typography()
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL, scheme)
            val look = LookResolver.resolve(
                LayoutPacks.ORBITAL,
                scheme,
                extra,
                palette.effects,
                palette.desktopAdaptation,
            )

            val frostedTokens = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
                glassEnabled = true,
            )
            assertEquals("${palette.key} frosted Orbital modal surfaceColor must be Transparent", Color.Transparent, frostedTokens.surfaceColor)
            assertNull("${palette.key} frosted Orbital modal border must be null", frostedTokens.border)

            val rawBaseTint = if (look.paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = frostedTokens.opaqueSurfaceRef,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                frostedTokens.opaqueSurfaceRef
            }
            val modalTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = rawBaseTint,
                alpha = ORBITAL_MODAL_GLASS_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
            )
            val bodyEnvelope = listOf(frostedTokens.opaqueSurfaceRef) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = modalTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ORBITAL_GLASS_REFRACTION,
            )
            val orbitalHeaderOverlay = frostedTokens.panelStyle.headerBackground
            assertEquals(
                "${palette.key} Orbital modal headerBackground must remain translucent 10% tint",
                0.10f,
                orbitalHeaderOverlay.alpha,
                0.005f,
            )
            val headerEnvelope = bodyEnvelope.map { bg -> ColorContrast.compositeOver(orbitalHeaderOverlay, bg) }

            bodyEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} Orbital modal contentColor vs body[$idx]", frostedTokens.contentColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal dismissContent vs body[$idx]", frostedTokens.dismissContent, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal borderColor vs body[$idx]", frostedTokens.borderColor, bg, ColorContrast.WCAG_AA_CHROME)
                assertMinContrast("${palette.key} Orbital sheet dragHandleColor vs body[$idx]", frostedTokens.dragHandleColor, bg, ColorContrast.WCAG_AA_CHROME)
            }
            headerEnvelope.forEachIndexed { idx, bg ->
                assertMinContrast("${palette.key} Orbital modal headerForeground vs header[$idx]", frostedTokens.headerForeground, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.titleColor vs header[$idx]", frostedTokens.panelStyle.titleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal subtitleColor vs header[$idx]", frostedTokens.subtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.headerSubtitleColor vs header[$idx]", frostedTokens.panelStyle.headerSubtitleColor, bg, ColorContrast.WCAG_AA_TEXT)
                assertMinContrast("${palette.key} Orbital modal panelStyle.closeIconTint vs header[$idx]", frostedTokens.panelStyle.closeIconTint, bg, ColorContrast.WCAG_AA_CHROME)
            }

            // Opaque fallback when glassEnabled = false
            val opaqueTokens = modalChromeTokens(
                pack = LayoutPacks.ORBITAL,
                accentColor = scheme.primary,
                colorScheme = scheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
                glassEnabled = false,
            )
            assertEquals("${palette.key} opaque Orbital modal surfaceColor must match opaqueSurfaceRef", opaqueTokens.opaqueSurfaceRef, opaqueTokens.surfaceColor)
            assertMinContrast("${palette.key} opaque Orbital modal contentColor vs surface", opaqueTokens.contentColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal headerForeground vs headerBg", opaqueTokens.headerForeground, opaqueTokens.headerBackgroundRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal subtitleColor vs subtitleBg", opaqueTokens.subtitleColor, opaqueTokens.subtitleBackgroundRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal dismissContent vs surface", opaqueTokens.dismissContent, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_TEXT)
            assertMinContrast("${palette.key} opaque Orbital modal borderColor vs surface", opaqueTokens.borderColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)
            assertMinContrast("${palette.key} opaque Orbital sheet dragHandleColor vs surface", opaqueTokens.dragHandleColor, opaqueTokens.opaqueSurfaceRef, ColorContrast.WCAG_AA_CHROME)

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }
}
