package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveFrostedSegmentedBarBorders
import app.linkpoint.viewer.ui.components.resolveThemedTabRowStyle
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
    fun orbitalFrostedSegmentedSubViewBar_meetsWcagAaTextAndBorderContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val activeEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.segActiveContainer,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_ACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = ColorContrast.isLightSurface(look.segActiveContainer),
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val inactiveEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.segInactiveContainer,
                alpha = ColorContrast.LIQUID_GLASS_SEGMENTED_INACTIVE_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_SEGMENTED_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val borders = resolveFrostedSegmentedBarBorders(
                look = look,
                primary = scheme.primary,
                outlineVariant = scheme.outlineVariant,
            )

            assertEquals(5, activeEnvelope.size)
            assertEquals(5, inactiveEnvelope.size)

            activeEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} segActiveContent vs $surfaceLabel",
                    look.segActiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frostedActiveBorder vs $surfaceLabel",
                    borders.activeBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            inactiveEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} segInactiveContent vs $surfaceLabel",
                    look.segInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} frostedOuterBorder vs $surfaceLabel",
                    borders.outerBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque non-frosted layout pack verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            val opaqueActiveBg = if (opaqueLook.segActiveContainer == Color.Transparent) {
                opaqueScheme.surface
            } else {
                opaqueLook.segActiveContainer
            }
            val opaqueInactiveBg = if (opaqueLook.segInactiveContainer == Color.Transparent) {
                opaqueScheme.surface
            } else {
                opaqueLook.segInactiveContainer
            }
            assertMinContrast(
                "${palette.key} opaque segActiveContent",
                opaqueLook.segActiveContent,
                opaqueActiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque segInactiveContent",
                opaqueLook.segInactiveContent,
                opaqueInactiveBg,
                ColorContrast.WCAG_AA_TEXT,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalFrostedTextField_meetsWcagAaTextAndBorderContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val inputEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = look.inputContainer,
                alpha = ColorContrast.LIQUID_GLASS_INPUT_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_INPUT_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            assertEquals(5, inputEnvelope.size)

            inputEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} inputTextColor vs $surfaceLabel",
                    look.inputTextColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputPlaceholderColor vs $surfaceLabel",
                    look.inputPlaceholderColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputFocusedLabelColor vs $surfaceLabel",
                    look.inputFocusedLabelColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputSupportingTextColor vs $surfaceLabel",
                    look.inputSupportingTextColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} inputFocusedBorder vs $surfaceLabel",
                    look.inputFocusedBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
                assertMinContrast(
                    "${palette.key} inputUnfocusedBorder vs $surfaceLabel",
                    look.inputUnfocusedBorder,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque mode verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            assertMinContrast(
                "${palette.key} opaque inputTextColor",
                opaqueLook.inputTextColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputPlaceholderColor",
                opaqueLook.inputPlaceholderColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputFocusedLabelColor",
                opaqueLook.inputFocusedLabelColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputSupportingTextColor",
                opaqueLook.inputSupportingTextColor,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque inputFocusedBorder",
                opaqueLook.inputFocusedBorder,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            )
            assertMinContrast(
                "${palette.key} opaque inputUnfocusedBorder",
                opaqueLook.inputUnfocusedBorder,
                opaqueLook.inputContainer,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }

    @Test
    fun orbitalFrostedTabRow_meetsWcagAaTextAndDividerContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val regressionPalettes = setOf("stargate_atlantis", "calm", "cobalt", "paper", "liquid_glass_dark")
        var checkedRegressions = 0

        for (palette in Palettes.ALL) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.ORBITAL)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.ORBITAL)
            val look = LookResolver.resolve(LayoutPacks.ORBITAL, scheme, extra, palette.effects)
            val tabRowStyle = resolveThemedTabRowStyle(look)
            val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
            val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
            val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

            val tabEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = tabRowStyle.containerColor,
                alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            assertEquals(5, tabEnvelope.size)

            tabEnvelope.forEachIndexed { idx, bg ->
                val surfaceLabel = if (idx == 0) "opaque" else "frosted[$idx]"
                assertMinContrast(
                    "${palette.key} tab contentColor vs $surfaceLabel",
                    tabRowStyle.contentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} tab unselectedContentColor vs $surfaceLabel",
                    tabRowStyle.unselectedContentColor,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertMinContrast(
                    "${palette.key} tab dividerColor vs $surfaceLabel",
                    tabRowStyle.dividerColor,
                    bg,
                    ColorContrast.WCAG_AA_CHROME,
                )
            }

            // Opaque mode verification
            val opaqueScheme = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
            val opaqueExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
            val opaqueLook = LookResolver.resolve(LayoutPacks.DEFAULT, opaqueScheme, opaqueExtra, palette.effects)
            val opaqueTabStyle = resolveThemedTabRowStyle(opaqueLook)
            assertMinContrast(
                "${palette.key} opaque tab contentColor",
                opaqueTabStyle.contentColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque tab unselectedContentColor",
                opaqueTabStyle.unselectedContentColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_TEXT,
            )
            assertMinContrast(
                "${palette.key} opaque tab dividerColor",
                opaqueTabStyle.dividerColor,
                opaqueTabStyle.containerColor,
                ColorContrast.WCAG_AA_CHROME,
            )

            if (palette.key in regressionPalettes) {
                checkedRegressions++
            }
        }

        assertEquals(regressionPalettes.size, checkedRegressions)
    }
}
