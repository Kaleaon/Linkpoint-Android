package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

internal data class ResolvedLiquidGlassChromeTokens(
    val foreground: Color,
    val secondaryForeground: Color,
    val accentForeground: Color,
    val rimBorder: Color,
    val activePillBorder: Color,
)

/**
 * Resolves the Liquid Glass shell chrome contrast envelope and the 5 `liquidGlass*` tokens.
 *
 * When [highContrast] is `true`, collapses the chrome envelope to opaque
 * `colorScheme.surfaceContainerHigh` so all 5 tokens meet the elevated [textFloor] (`7.0:1`)
 * and [chromeFloor] (`4.5:1`) floors across all 64 canonical palettes (Standard and OLED Void).
 */
internal fun resolveLiquidGlassChromeTokens(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    isFrosted: Boolean,
    highContrast: Boolean,
    textFloor: Double,
    chromeFloor: Double,
    frostedCardEnvelope: List<Color>,
    withPaletteOverlay: (Color) -> Color,
): ResolvedLiquidGlassChromeTokens {
    val liquidGlassChromeBaseTint = withPaletteOverlay(colorScheme.surfaceContainerHigh)
    val liquidGlassChromeEnvelope = if (highContrast) {
        listOf(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
    } else {
        buildList {
            add(colorScheme.surfaceContainerHigh.copy(alpha = 1f))
            if (isFrosted) {
                addAll(frostedCardEnvelope)
                val sectionTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = liquidGlassChromeBaseTint,
                    alpha = 0.78f,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                    minTextContrast = textFloor,
                )
                val sectionEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = sectionTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = 0.85f,
                )
                addAll(sectionEnvelope)
                val insetOverlay = resolveFrostedInsetContainerColor(
                    colorScheme = colorScheme,
                    isLight = extra.isLight,
                )
                addAll(sectionEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) })
                addAll(frostedCardEnvelope.map { ColorContrast.compositeOver(insetOverlay, it) })
            }
            val railTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_RAIL_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
                minTextContrast = textFloor,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = railTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_RAIL_REFRACTION,
                ),
            )
            val topBarTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_TOPBAR_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                minTextContrast = textFloor,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = topBarTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_TOPBAR_REFRACTION,
                ),
            )
            val dockTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = liquidGlassChromeBaseTint,
                alpha = ColorContrast.LIQUID_GLASS_DOCK_ALPHA,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                minTextContrast = textFloor,
            )
            addAll(
                ColorContrast.liquidGlassCompositeEnvelope(
                    tint = dockTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_DOCK_REFRACTION,
                ),
            )
        }
    }
    val liquidGlassForeground = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.onSurface,
        liquidGlassChromeEnvelope,
        textFloor,
    )
    val liquidGlassSecondaryForeground = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.onSurfaceVariant,
        liquidGlassChromeEnvelope,
        textFloor,
    )
    val liquidGlassAccentForeground = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.primary,
        liquidGlassChromeEnvelope,
        textFloor,
    )
    val liquidGlassRimBorder = ColorContrast.ensureMinContrastAgainstAll(
        colorScheme.outlineVariant,
        liquidGlassChromeEnvelope,
        chromeFloor,
    )
    val liquidGlassActivePillBorder = ColorContrast.ensureMinContrast(
        colorScheme.outlineVariant,
        colorScheme.primaryContainer.copy(alpha = 1f),
        chromeFloor,
    )
    return ResolvedLiquidGlassChromeTokens(
        foreground = liquidGlassForeground,
        secondaryForeground = liquidGlassSecondaryForeground,
        accentForeground = liquidGlassAccentForeground,
        rimBorder = liquidGlassRimBorder,
        activePillBorder = liquidGlassActivePillBorder,
    )
}
