package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadialHudStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossBase
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroGlossColors
import app.linkpoint.viewer.ui.components.resolveFrutigerAeroOuterRimColor
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens

/**
 * Resolves [WorldRadialPieMenuContent] slice fills, borders, and label ink for [look].
 * Under [SurfaceTreatment.GLOSS], enforces opaque fills when [glassEnabled] is `false`, derives
 * WCAG-verified outer rims via [resolveFrutigerAeroOuterRimColor], and calibrates active/inactive
 * slice labels via [ColorContrast.bestOnGlossedColor].
 * Under Pip-Boy CRT chrome ([NavChrome.PIP_BOY] or [CardStyle.CRT]), derives active and inactive
 * slice borders from [resolvePipBoyRuntimeContrastTokens] and clamps both via
 * [ColorContrast.ensureMinContrastAgainstAll] to at least [ColorContrast.WCAG_AA_CHROME] (`3.0:1`)
 * across `hudOverlaySurface`, `primaryContainer`, and composited black/white 3D viewport backdrops.
 * Under [SurfaceTreatment.FROSTED], routes inactive slice dividers and labels through the
 * [ResolvedLook.liquidGlassRimBorder] and [ResolvedLook.liquidGlassForeground] tokens calibrated
 * against the radial backdrop's [ColorContrast.liquidGlassCompositeEnvelope] when [glassEnabled]
 * is `true`, and falls back to opaque fills with standard chrome strokes and `onSurface` ink when
 * [glassEnabled] is `false`.
 */
internal fun resolveRadialPieSliceColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors,
    look: ResolvedLook,
    glassEnabled: Boolean,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        trackFill = extra.trackFill,
        highContrast = highContrast,
    ),
): RadialPieSliceColors {
    val surfaceTreatment = look.surfaceTreatment
    // Callers may pass pre-resolved high-contrast tokens without repeating the
    // flag; the tokens carry it so contrast floors cannot silently drop.
    val effectiveHighContrast = highContrast || stateTokens.highContrast
    val textFloor = if (effectiveHighContrast) 7.0 else ColorContrast.WCAG_AA_TEXT
    val chromeFloor = if (effectiveHighContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
    if (surfaceTreatment == SurfaceTreatment.GLOSS || look.look.card == CardStyle.GLOSS) {
        val aeroColors = resolveFrutigerAeroGlossColors(colorScheme, extra)
        val activeFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(colorScheme.primaryContainer, glassEnabled),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        val inactiveFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(colorScheme.hudOverlaySurface(look), glassEnabled),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        val disabledFill = highContrastGlossFill(
            resolveFrutigerAeroGlossBase(
                stateTokens.hudDisabledContainerColor,
                glassEnabled,
            ),
            effectiveHighContrast,
            aeroColors.highlight,
        )
        return RadialPieSliceColors(
            activeFill = activeFill,
            activeStroke = resolveFrutigerAeroOuterRimColor(activeFill, aeroColors.accent, minRatio = chromeFloor),
            activeText = ColorContrast.bestOnGlossedColor(
                base = activeFill,
                highlight = aeroColors.highlight,
                preferred = colorScheme.onPrimaryContainer,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            ),
            inactiveFill = inactiveFill,
            inactiveStroke = resolveFrutigerAeroOuterRimColor(inactiveFill, aeroColors.accent, minRatio = chromeFloor),
            inactiveText = ColorContrast.bestOnGlossedColor(
                base = inactiveFill,
                highlight = aeroColors.highlight,
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onPrimaryContainer,
                minRatio = textFloor,
            ),
            disabledFill = disabledFill,
            disabledStroke = stateTokens.hudDisabledBorderColor,
            disabledText = if (effectiveHighContrast) {
                ColorContrast.bestOnGlossedColor(
                    base = disabledFill,
                    highlight = aeroColors.highlight,
                    preferred = stateTokens.hudDisabledContentColor,
                    alternate = colorScheme.onSurface,
                    minRatio = textFloor,
                )
            } else {
                stateTokens.hudDisabledContentColor
            },
        )
    }
    if (isPipBoyRadialPieLook(look)) {
        return resolvePipBoyRadialPieSliceColors(
            colorScheme = colorScheme,
            extra = extra,
            look = look,
            textFloor = textFloor,
            chromeFloor = chromeFloor,
            stateTokens = stateTokens,
            highContrast = effectiveHighContrast,
        )
    }
    if (look.radialHudStyle == RadialHudStyle.CYBERPUNK_OCTAGON) {
        return resolveCyberpunkRadialPieSliceColors(colorScheme, extra, look, effectiveHighContrast, stateTokens)
    }
    if (surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
        val porcelainHighlight = if (extra.isLight) colorScheme.surfaceContainerLowest else extra.specularHighlight
        val rawActiveBase = highContrastGlossFill(
            colorScheme.primaryContainer.copy(alpha = 1f),
            effectiveHighContrast,
        )
        val activeGel = resolveMacAquaGelStyle(
            containerColor = rawActiveBase,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onPrimaryContainer,
            alternateForeground = colorScheme.onSurface,
            minContrastRatio = textFloor,
        )
        val activeFill = activeGel.base.copy(alpha = 1f)
        val activeEnvelope = if (glassEnabled) {
            listOf(activeFill, activeGel.specularPeakSurface)
        } else {
            listOf(activeFill)
        }

        val rawInactiveBase = highContrastGlossFill(
            colorScheme.hudOverlaySurface(look, glassEnabled = glassEnabled),
            effectiveHighContrast,
        )
        val inactiveGel = resolveMacAquaGelStyle(
            containerColor = rawInactiveBase,
            primary = colorScheme.primary,
            scrim = colorScheme.scrim,
            specularHighlight = extra.specularHighlight,
            foreground = colorScheme.onSurface,
            alternateForeground = colorScheme.onPrimaryContainer,
            minContrastRatio = textFloor,
        )
        val inactiveFill = if (glassEnabled) inactiveGel.base else inactiveGel.base.copy(alpha = 1f)
        val porcelainEnvelope = resolveMacAquaPorcelainEnvelope(
            fill = inactiveFill,
            highlight = porcelainHighlight,
            shadow = colorScheme.scrim,
            specularPeak = inactiveGel.specularPeakSurface,
            isLight = extra.isLight,
            glassEnabled = glassEnabled,
        )

        val disabledFill = highContrastGlossFill(
            if (!glassEnabled) {
                colorScheme.surfaceContainerLowest.copy(alpha = 1f)
            } else {
                stateTokens.hudDisabledContainerColor
            },
            effectiveHighContrast,
        )
        val disabledOpaque = disabledFill.copy(alpha = 1f)
        return RadialPieSliceColors(
            activeFill = activeFill,
            activeStroke = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = activeEnvelope,
                minRatio = chromeFloor,
            ),
            activeText = ColorContrast.ensureMinContrastAgainstAll(
                fg = activeGel.contentColor ?: colorScheme.onPrimaryContainer,
                backgrounds = activeEnvelope,
                minRatio = textFloor,
            ),
            inactiveFill = inactiveFill,
            inactiveStroke = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outline,
                backgrounds = porcelainEnvelope,
                minRatio = chromeFloor,
            ),
            inactiveText = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onSurface,
                backgrounds = porcelainEnvelope,
                minRatio = textFloor,
            ),
            disabledFill = disabledFill,
            disabledStroke = if (effectiveHighContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = stateTokens.hudDisabledBorderColor,
                    backgrounds = listOf(disabledOpaque),
                    minRatio = chromeFloor,
                )
            } else {
                stateTokens.hudDisabledBorderColor
            },
            disabledText = if (effectiveHighContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = stateTokens.hudDisabledContentColor,
                    backgrounds = listOf(disabledOpaque),
                    minRatio = textFloor,
                )
            } else {
                stateTokens.hudDisabledContentColor
            },
            activeHighlight = activeGel.highlight,
        )
    }
    val isFrostedSurface = surfaceTreatment == SurfaceTreatment.FROSTED
    val useFrostedGlass = isFrostedSurface && glassEnabled
    val frostedEnvelope = if (useFrostedGlass) {
        val baseTint = if (look.paletteOverlayEnabled) {
            ColorContrast.applyLiquidGlassOverlayTint(
                tint = colorScheme.surfaceContainerHigh,
                overlayColor = look.paletteOverlayColor,
                overlayOpacity = look.paletteOverlayOpacity,
                overlayBlendMode = look.paletteOverlayBlendMode,
            )
        } else {
            colorScheme.surfaceContainerHigh
        }
        val backdropTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = baseTint,
            alpha = RADIAL_PIE_FROSTED_BACKDROP_ALPHA,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
            minTextContrast = textFloor,
        )
        ColorContrast.liquidGlassCompositeEnvelope(
            tint = backdropTint,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
            refractionStrength = RADIAL_PIE_FROSTED_BACKDROP_REFRACTION,
        )
    } else {
        emptyList()
    }
    val isBrutalist = look.navChrome == NavChrome.BRUTALIST || look.chromeProfile == ChromeProfile.BRUTALIST
    val useOpaqueHudBorders = isBrutalist || (isFrostedSurface && !glassEnabled) || (!isFrostedSurface && look.hudOverlayBorderAlpha >= 1f)
    val activeFill = highContrastGlossFill(colorScheme.primaryContainer, effectiveHighContrast)
    val inactiveFill = highContrastGlossFill(
        if (isFrostedSurface && !glassEnabled) {
            colorScheme.hudOverlaySurface(look).copy(alpha = 1f)
        } else {
            colorScheme.hudOverlaySurface(look)
        },
        effectiveHighContrast,
    )
    val disabledFill = highContrastGlossFill(
        if (isFrostedSurface && !glassEnabled) {
            colorScheme.surfaceContainerLowest.copy(alpha = 1f)
        } else {
            stateTokens.hudDisabledContainerColor
        },
        effectiveHighContrast,
    )
    val activeBackdrops = if (activeFill.alpha >= 1f) {
        listOf(activeFill.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(activeFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(activeFill, ColorContrast.WHITE),
        )
    }
    val inactiveBackdrops = if (inactiveFill.alpha >= 1f) {
        listOf(inactiveFill.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(inactiveFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(inactiveFill, ColorContrast.WHITE),
        )
    }
    val disabledBackdrops = if (disabledFill.alpha >= 1f) {
        listOf(disabledFill.copy(alpha = 1f))
    } else {
        listOf(
            ColorContrast.compositeOver(disabledFill, ColorContrast.BLACK),
            ColorContrast.compositeOver(disabledFill, ColorContrast.WHITE),
        )
    }
    val activeStroke = when {
        useFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onPrimaryContainer,
            backgrounds = listOf(activeFill.copy(alpha = 1f)),
            minRatio = chromeFloor,
        )

        useOpaqueHudBorders -> {
            val border = colorScheme.hudOverlayBorderColor(
                look = look,
                baseColor = colorScheme.onPrimaryContainer,
                minAlpha = 1f,
                surfaceBackground = activeFill,
                glassEnabled = glassEnabled,
            )
            if (effectiveHighContrast && !look.highContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = border,
                    backgrounds = activeBackdrops,
                    minRatio = chromeFloor,
                ).copy(alpha = 1f)
            } else {
                border
            }
        }

        else -> colorScheme.onPrimaryContainer.copy(alpha = 0.28f)
    }
    val inactiveStroke = when {
        useFrostedGlass -> ColorContrast.ensureMinContrastAgainstAll(
            fg = look.liquidGlassRimBorder,
            backgrounds = frostedEnvelope,
            minRatio = chromeFloor,
        )

        useOpaqueHudBorders -> {
            val border = colorScheme.hudOverlayBorderColor(
                look = look,
                baseColor = colorScheme.outlineVariant,
                minAlpha = 1f,
                surfaceBackground = inactiveFill,
                glassEnabled = glassEnabled,
            )
            if (effectiveHighContrast && !look.highContrast) {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = border,
                    backgrounds = inactiveBackdrops,
                    minRatio = chromeFloor,
                ).copy(alpha = 1f)
            } else {
                border
            }
        }

        else -> colorScheme.onSurface.copy(alpha = 0.16f)
    }
    return RadialPieSliceColors(
        activeFill = activeFill,
        activeStroke = activeStroke,
        activeText = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onPrimaryContainer,
            backgrounds = activeBackdrops,
            minRatio = textFloor,
        ),
        inactiveFill = inactiveFill,
        inactiveStroke = inactiveStroke,
        inactiveText = if (useFrostedGlass) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = look.liquidGlassForeground,
                backgrounds = frostedEnvelope,
                minRatio = textFloor,
            )
        } else {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.onSurface,
                backgrounds = inactiveBackdrops,
                minRatio = textFloor,
            )
        },
        disabledFill = disabledFill,
        disabledStroke = stateTokens.hudDisabledBorderColor,
        disabledText = if (effectiveHighContrast) {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = stateTokens.hudDisabledContentColor,
                backgrounds = disabledBackdrops,
                minRatio = textFloor,
            )
        } else {
            stateTokens.hudDisabledContentColor
        },
    )
}

/**
 * In high contrast, a mid-luminance gloss fill cannot reach a 7:1 text ratio
 * with any foreground against both the base fill and its peak specular gloss
 * (black needs fill luminance >= 0.30, white <= 0.10).
 * Shift the fill away from whichever endpoint (black/white) already contrasts
 * better, by the smallest blend that makes 7:1 reachable. No-op otherwise.
 */
private fun highContrastGlossFill(
    fill: Color,
    highContrast: Boolean,
    highlight: Color? = null,
): Color {
    if (!highContrast) return fill
    val opaque = fill.copy(alpha = 1f)
    fun minEndpointRatio(endpoint: Color, candidate: Color): Double {
        val baseRatio = ColorContrast.contrastRatio(endpoint, candidate)
        if (highlight == null) return baseRatio
        val glossed = ColorContrast.aeroGlossCompositedSurface(candidate, highlight)
        return minOf(baseRatio, ColorContrast.contrastRatio(endpoint, glossed))
    }
    val whiteRatio = minEndpointRatio(ColorContrast.WHITE, opaque)
    val blackRatio = minEndpointRatio(ColorContrast.BLACK, opaque)
    if (maxOf(whiteRatio, blackRatio) >= 7.0) return fill
    val endpoint = if (whiteRatio >= blackRatio) ColorContrast.WHITE else ColorContrast.BLACK
    val away = if (endpoint == ColorContrast.WHITE) ColorContrast.BLACK else ColorContrast.WHITE
    var lo = 0f
    var hi = 1f
    repeat(24) {
        val mid = (lo + hi) / 2f
        val candidate = ColorContrast.blend(opaque, away, mid)
        if (minEndpointRatio(endpoint, candidate) >= 7.0) hi = mid else lo = mid
    }
    return ColorContrast.blend(opaque, away, hi).copy(alpha = fill.alpha)
}
