package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.HudChipBorderColorRole
import app.linkpoint.viewer.theme.HudChipInactiveColorRole
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

private fun frostedChipCompositeEnvelope(
    baseSurface: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): List<Color> {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val isLight = extra?.isLight ?: (ColorContrast.relativeLuminance(opaqueBase) >= 0.35)
    val highlight = extra?.specularHighlight ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val frostedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = opaqueBase,
        alpha = 0.74f,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.80f,
    )
    return ColorContrast.liquidGlassCompositeEnvelope(
        tint = frostedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = 0.80f,
    )
}

private fun resolveActiveChipBackground(
    accent: Color,
    isGlossed: Boolean,
    colorScheme: ColorScheme,
    extra: LinkpointColors?,
    highContrast: Boolean,
): Color {
    val rawBg = accent.copy(alpha = 1f)
    if (!highContrast) return rawBg
    val textFloor = ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
    if (isGlossed) {
        val highlight = ColorContrast.specularHighlightFor(colorScheme, extra)
        val glossed = ColorContrast.aeroGlossCompositedSurface(rawBg, highlight)
        val whiteOk = ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg) >= textFloor &&
            ColorContrast.contrastRatio(ColorContrast.WHITE, glossed) >= textFloor
        val blackOk = ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg) >= textFloor &&
            ColorContrast.contrastRatio(ColorContrast.BLACK, glossed) >= textFloor
        if (whiteOk || blackOk) return rawBg
        val contrastTarget = if (ColorContrast.relativeLuminance(rawBg) < 0.25) {
            ColorContrast.WHITE
        } else {
            ColorContrast.BLACK
        }
        var adjusted = ColorContrast.ensureMinContrast(
            fg = rawBg,
            bg = contrastTarget,
            minRatio = textFloor,
        )
        val adjustedGlossed = ColorContrast.aeroGlossCompositedSurface(adjusted, highlight)
        if (ColorContrast.contrastRatio(contrastTarget, adjustedGlossed) < textFloor) {
            adjusted = ColorContrast.ensureMinContrast(
                fg = adjusted,
                bg = contrastTarget,
                minRatio = textFloor + 1.5,
            )
        }
        return adjusted
    }
    val maxPossible = maxOf(
        ColorContrast.contrastRatio(ColorContrast.WHITE, rawBg),
        ColorContrast.contrastRatio(ColorContrast.BLACK, rawBg),
    )
    if (maxPossible >= textFloor) return rawBg
    val contrastTarget = if (ColorContrast.relativeLuminance(rawBg) < 0.18) {
        ColorContrast.WHITE
    } else {
        ColorContrast.BLACK
    }
    return ColorContrast.ensureMinContrast(
        fg = rawBg,
        bg = contrastTarget,
        minRatio = textFloor,
    )
}

/**
 * Computes the foreground and opaque reference background for [ThemedHudChip] in both
 * active and inactive states across all [NavChrome] styles via exhaustive [LookResolver.hudChipChromeFor].
 */
fun hudChipColors(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Pair<Color, Color> {
    val chipChrome = LookResolver.hudChipChromeFor(navChrome)
    val textFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_TEXT_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    if (active) {
        val isGlossed = chipChrome.inactiveColorRole == HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH
        val bg = resolveActiveChipBackground(
            accent = accent,
            isGlossed = isGlossed,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
        val fg = if (isGlossed) {
            activeGlossedAccentForeground(bg, colorScheme, extra, minRatio = textFloor)
        } else {
            activeAccentForeground(bg, colorScheme, extra, minRatio = textFloor)
        }
        return fg to bg
    }
    return when (chipChrome.inactiveColorRole) {
        HudChipInactiveColorRole.ACCENT_ON_BACKGROUND -> {
            val fg = ColorContrast.ensureMinContrast(accent, colorScheme.background, textFloor)
            fg to colorScheme.background
        }

        HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerLow, textFloor)
            fg to colorScheme.surfaceContainerLow
        }

        HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW -> {
            val fg = ColorContrast.ensureMinContrast(accent, colorScheme.surfaceContainerLow, textFloor)
            fg to colorScheme.surfaceContainerLow
        }

        HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = if (glassEnabled && !highContrast) {
                val backgrounds = listOf(colorScheme.surfaceContainerHigh) + frostedChipCompositeEnvelope(
                    baseSurface = colorScheme.surfaceContainerHigh,
                    colorScheme = colorScheme,
                    extra = extra,
                )
                ColorContrast.ensureMinContrastAgainstAll(
                    colorScheme.onSurface,
                    backgrounds,
                    textFloor,
                )
            } else {
                ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerHigh, textFloor)
            }
            fg to colorScheme.surfaceContainerHigh
        }

        HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = ColorContrast.bestOnGlossedColor(
                base = colorScheme.surfaceContainerHigh,
                highlight = ColorContrast.specularHighlightFor(colorScheme, extra),
                preferred = colorScheme.onSurface,
                alternate = colorScheme.onBackground,
                minRatio = textFloor,
            )
            fg to colorScheme.surfaceContainerHigh
        }

        HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH -> {
            val fg = ColorContrast.ensureMinContrast(colorScheme.onSurface, colorScheme.surfaceContainerHigh, textFloor)
            fg to colorScheme.surfaceContainerHigh
        }
    }
}

/**
 * Computes the high-contrast border / accent-bar color for an active stateful [ThemedHudChip]
 * so the non-color active indicator (`2.dp` border on framed [NavChrome] packs or `3.dp` bottom
 * bar on [NavChrome.TOP_PIVOT]) meets WCAG contrast across every palette × layout pair.
 */
fun hudChipActiveBorderColor(
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Color {
    val isGlossed = LookResolver.hudChipChromeFor(navChrome).borderColorRole == HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE
    val bg = resolveActiveChipBackground(
        accent = accent,
        isGlossed = isGlossed,
        colorScheme = colorScheme,
        extra = extra,
        highContrast = highContrast,
    )
    val minRatio = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_TEXT
    }
    return if (isGlossed) {
        activeGlossedAccentForeground(bg, colorScheme, extra, minRatio = minRatio)
    } else {
        activeAccentForeground(bg, colorScheme, extra, minRatio = minRatio)
    }
}

/**
 * Returns the active visual cue thickness for a stateful [ThemedHudChip] under [navChrome]
 * from [LookResolver.hudChipChromeFor]: `3.dp` bottom bar for [NavChrome.TOP_PIVOT], `1.dp`
 * hairline/wireframe border for [NavChrome.BRUTALIST], [NavChrome.BOTTOM_TERMINAL], and
 * [NavChrome.LEFT_RAIL], and `2.dp` active border for all other framed packs.
 */
fun hudChipActiveCueThickness(navChrome: NavChrome): Dp = LookResolver.hudChipChromeFor(navChrome).activeCueThickness

/**
 * Resolved border colors for [ThemedHudChip]. When [separatorColor] is non-null (for example
 * on active LCARS `ACCENT_ALWAYS` chips where a single color cannot meet contrast against the
 * bright active fill, `#000000` backdrop, and `#FFFFFF` bright 3D scenes), [ThemedHudChip] draws
 * a dual-ring border: an outer [borderColor] ring painted over a wider inner [separatorColor]
 * ring so every adjacent color boundary meets the active WCAG chrome floor.
 */
@Immutable
data class HudChipBorderColors(
    val borderColor: Color,
    val separatorColor: Color? = null,
)

/**
 * Computes the WCAG 2.2 SC 1.4.11 (`>= 3.0:1`, or `>= 4.5:1` in high-contrast mode) border
 * color and optional dark-gap separator color for [ThemedHudChip] across all [NavChrome] styles
 * via exhaustive [LookResolver.hudChipChromeFor].
 *
 * For active [HudChipBorderColorRole.ACCENT_ALWAYS] chips (LCARS), follows the dark-gap dual-ring
 * pattern from `LcarsChromeColors`: when [highContrast] is enabled or no single color can meet
 * `chromeFloor` against `referenceBg`, `colorScheme.background`, and [Color.White], returns a
 * dark-gap [HudChipBorderColors.separatorColor] calibrated against `referenceBg` and an outer
 * [HudChipBorderColors.borderColor] calibrated against `colorScheme.background`, [Color.White],
 * and `separatorColor`. Inactive LCARS chips and non-LCARS layouts preserve single-ring borders
 * (`separatorColor == null`).
 */
fun hudChipBorderColors(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): HudChipBorderColors {
    val chipChrome = LookResolver.hudChipChromeFor(navChrome)
    val chromeFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val referenceBg = if (active) {
        resolveActiveChipBackground(
            accent = accent,
            isGlossed = chipChrome.borderColorRole == HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE,
            colorScheme = colorScheme,
            extra = extra,
            highContrast = highContrast,
        )
    } else {
        when (chipChrome.inactiveColorRole) {
            HudChipInactiveColorRole.ACCENT_ON_BACKGROUND -> colorScheme.background

            HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_LOW,
            HudChipInactiveColorRole.ACCENT_ON_CONTAINER_LOW,
            -> colorScheme.surfaceContainerLow

            HudChipInactiveColorRole.FROSTED_ON_SURFACE_ON_CONTAINER_HIGH,
            HudChipInactiveColorRole.GLOSS_ON_SURFACE_ON_CONTAINER_HIGH,
            HudChipInactiveColorRole.ON_SURFACE_ON_CONTAINER_HIGH,
            -> colorScheme.surfaceContainerHigh
        }
    }
    if (chipChrome.borderColorRole == HudChipBorderColorRole.ACCENT_ALWAYS && active) {
        val opaqueAccent = accent.copy(alpha = 1f)
        val opaqueRefBg = referenceBg.copy(alpha = 1f)
        val backdrop = colorScheme.background.copy(alpha = 1f)
        val singleBandBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = opaqueAccent,
            backgrounds = listOf(opaqueRefBg, backdrop, ColorContrast.WHITE),
            minRatio = chromeFloor,
        )
        val singleBandPasses = ColorContrast.contrastRatio(singleBandBorder, opaqueRefBg) >= chromeFloor &&
            ColorContrast.contrastRatio(singleBandBorder, backdrop) >= chromeFloor &&
            ColorContrast.contrastRatio(singleBandBorder, ColorContrast.WHITE) >= chromeFloor
        if (!highContrast && singleBandPasses) {
            return HudChipBorderColors(borderColor = singleBandBorder)
        }
        val separatorColor = ColorContrast.ensureMinContrast(
            fg = backdrop,
            bg = opaqueRefBg,
            minRatio = chromeFloor,
        )
        val outerBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = opaqueAccent,
            backgrounds = listOf(backdrop, ColorContrast.WHITE, separatorColor),
            minRatio = chromeFloor,
        )
        val dualRingPasses = ColorContrast.contrastRatio(separatorColor, opaqueRefBg) >= chromeFloor &&
            ColorContrast.contrastRatio(outerBorderColor, backdrop) >= chromeFloor &&
            ColorContrast.contrastRatio(outerBorderColor, ColorContrast.WHITE) >= chromeFloor &&
            ColorContrast.contrastRatio(outerBorderColor, separatorColor) >= chromeFloor
        return if (dualRingPasses || !singleBandPasses) {
            HudChipBorderColors(
                borderColor = outerBorderColor,
                separatorColor = separatorColor,
            )
        } else {
            HudChipBorderColors(borderColor = singleBandBorder)
        }
    }
    val singleColor = when (chipChrome.borderColorRole) {
        HudChipBorderColorRole.ACCENT_ALWAYS -> ColorContrast.ensureMinContrast(
            fg = accent,
            bg = referenceBg,
            minRatio = chromeFloor,
        )

        HudChipBorderColorRole.OUTLINE_VARIANT_ALWAYS -> if (highContrast) {
            ColorContrast.ensureMinContrast(fg = colorScheme.outlineVariant, bg = referenceBg, minRatio = chromeFloor)
        } else {
            colorScheme.outlineVariant
        }

        HudChipBorderColorRole.ACCENT_WHEN_ACTIVE -> {
            val raw = if (active) accent else colorScheme.outlineVariant
            if (highContrast) {
                ColorContrast.ensureMinContrast(fg = raw, bg = referenceBg, minRatio = chromeFloor)
            } else {
                raw
            }
        }

        HudChipBorderColorRole.FROSTED_ACCENT_WHEN_ACTIVE -> when {
            active -> if (highContrast) {
                ColorContrast.ensureMinContrast(fg = accent, bg = referenceBg, minRatio = chromeFloor)
            } else {
                accent
            }

            glassEnabled && !highContrast -> ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.outlineVariant,
                backgrounds = listOf(colorScheme.surfaceContainerHigh) + frostedChipCompositeEnvelope(
                    baseSurface = colorScheme.surfaceContainerHigh,
                    colorScheme = colorScheme,
                    extra = extra,
                ),
                minRatio = chromeFloor,
            )

            else -> ColorContrast.ensureMinContrast(
                fg = colorScheme.outlineVariant,
                bg = colorScheme.surfaceContainerHigh,
                minRatio = chromeFloor,
            )
        }

        HudChipBorderColorRole.GLOSS_ACCENT_WHEN_ACTIVE -> {
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
            if (active) {
                ColorContrast.ensureMinContrastAgainstBoth(
                    fg = accent,
                    bg1 = referenceBg,
                    bg2 = ColorContrast.aeroGlossCompositedSurface(referenceBg, glossHighlight),
                    minRatio = chromeFloor,
                )
            } else {
                val backgrounds = if (highContrast) {
                    listOf(
                        colorScheme.surfaceContainerHigh,
                        ColorContrast.aeroGlossCompositedSurface(colorScheme.surfaceContainerHigh, glossHighlight),
                    )
                } else {
                    listOf(
                        colorScheme.background,
                        colorScheme.surface,
                        colorScheme.surfaceContainerHigh,
                        ColorContrast.aeroGlossCompositedSurface(colorScheme.surfaceContainerHigh, glossHighlight),
                    )
                }
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.outlineVariant,
                    backgrounds = backgrounds,
                    minRatio = chromeFloor,
                )
            }
        }
    }
    return HudChipBorderColors(borderColor = singleColor)
}

/**
 * Computes the WCAG 2.2 SC 1.4.11 (>= 3.0:1, or >= 4.5:1 in high-contrast mode) outer border
 * color for [ThemedHudChip] across all [NavChrome] styles via [hudChipBorderColors].
 */
fun hudChipBorderColor(
    active: Boolean,
    accent: Color,
    navChrome: NavChrome,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Color = hudChipBorderColors(
    active = active,
    accent = accent,
    navChrome = navChrome,
    colorScheme = colorScheme,
    extra = extra,
    glassEnabled = glassEnabled,
    highContrast = highContrast,
).borderColor

data class HudChipBorderPolicy(
    val modifierBorder: BorderStroke?,
    val rimBorderColor: Color?,
    val rimBorderWidth: Dp,
    val separatorBorder: BorderStroke? = null,
)

fun resolveHudChipBorderPolicy(
    pack: LayoutPack,
    isActive: Boolean,
    effectiveBorder: BorderStroke?,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
    highContrast: Boolean = false,
    separatorBorder: BorderStroke? = null,
): HudChipBorderPolicy {
    val usesFrostedChipRim = LookResolver.effectiveSurfaceTreatment(pack, highContrast) == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost
    val solidColor = (effectiveBorder?.brush as? SolidColor)?.value
    return if (usesFrostedChipRim && (effectiveBorder == null || solidColor != null)) {
        HudChipBorderPolicy(
            modifierBorder = null,
            rimBorderColor = solidColor,
            rimBorderWidth = effectiveBorder?.width ?: 1.dp,
        )
    } else if (LookResolver.retroControlBevelFor(pack).enabled) {
        HudChipBorderPolicy(
            modifierBorder = null,
            rimBorderColor = null,
            rimBorderWidth = 1.dp,
        )
    } else {
        HudChipBorderPolicy(
            modifierBorder = effectiveBorder,
            rimBorderColor = null,
            rimBorderWidth = 1.dp,
            separatorBorder = separatorBorder,
        )
    }
}

/** Theme-adapted compact action pill/tile for the 3D HUD cockpit and toolbars. */
fun hudChipUsesShaderBackdrop(
    pack: LayoutPack,
    isActive: Boolean,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
    highContrast: Boolean = false,
    inAeroGlossHost: Boolean = false,
): Boolean = when {
    LookResolver.effectiveSurfaceTreatment(pack, highContrast) == SurfaceTreatment.FROSTED &&
        !isActive &&
        glassEnabled &&
        !inFrostedBackdropHost -> true

    LookResolver.effectiveSurfaceTreatment(pack, highContrast) == SurfaceTreatment.GLOSS &&
        !inAeroGlossHost -> true

    pack.navChrome == NavChrome.MAC_AQUA && isActive -> true

    else -> false
}

fun hudChipFrostedGlassAlpha(
    enabled: Boolean,
    hudOverlaySurfaceAlpha: Float = HUD_OVERLAY_SURFACE_ALPHA,
): Float = if (enabled) {
    0.74f
} else {
    hudOverlaySurfaceAlpha.coerceIn(HUD_OVERLAY_SURFACE_ALPHA, 1f)
}

fun hudChipFrostedCornerRadius(pack: LayoutPack): Dp = if (pack.look.chips || pack.look.card == CardStyle.FROSTED) {
    999.dp
} else {
    pack.cornerSmall.coerceAtLeast(6.dp)
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a chip's
 * [shape] so [Modifier.frutigerAeroGloss] and [Modifier.roundedTactileBevel] conform to both
 * default chip shapes and custom shape overrides (such as `DesktopCameraHud`'s `buttonShape`).
 */
fun resolveHudChipGlossCornerRadii(
    pack: LayoutPack,
    shape: Shape,
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    val fallback = if (pack.look.chips) 999.dp else pack.cornerSmall.coerceAtLeast(0.dp)
    return SurfaceCornerRadii.all(fallback)
}

/**
 * Pure, JVM-testable resolver deriving four-corner [SurfaceCornerRadii] from a chip's
 * [shape] so frosted [Modifier.themedLiquidGlass] chips conform to both default pack shapes
 * and custom shape overrides (such as `DesktopCameraHud`'s `buttonShape`).
 */
fun resolveHudChipFrostedCornerRadii(
    pack: LayoutPack,
    shape: Shape,
): SurfaceCornerRadii {
    if (shape == RectangleShape) return SurfaceCornerRadii.Zero
    if (shape is CornerBasedShape) {
        val probeDensity = Density(1f)
        val probeSize = Size(1000f, 1000f)
        return SurfaceCornerRadii(
            topStart = shape.topStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            topEnd = shape.topEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomEnd = shape.bottomEnd.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
            bottomStart = shape.bottomStart.toPx(probeSize, probeDensity).coerceAtLeast(0f).dp,
        )
    }
    return SurfaceCornerRadii.all(hudChipFrostedCornerRadius(pack))
}

fun hudChipSolidBackgroundColor(
    isActive: Boolean,
    activeBaseBg: Color,
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
): Color = when {
    isActive -> activeBaseBg
    resolvedLook.look.card == CardStyle.CAP -> colorScheme.background.copy(alpha = resolvedLook.hudChipInactiveAlpha)
    else -> resolvedLook.chipInactiveContainer.copy(alpha = resolvedLook.hudChipInactiveAlpha)
}

fun hudChipBackgroundColor(
    pack: LayoutPack,
    isActive: Boolean,
    enabled: Boolean,
    activeBaseBg: Color,
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean = true,
    inFrostedBackdropHost: Boolean = false,
    highContrast: Boolean = false,
    stateTokens: ThemedControlStateTokens? = null,
    inAeroGlossHost: Boolean = false,
): Color {
    if (
        hudChipUsesShaderBackdrop(
            pack = pack,
            isActive = isActive,
            glassEnabled = glassEnabled,
            inFrostedBackdropHost = inFrostedBackdropHost,
            highContrast = highContrast,
            inAeroGlossHost = inAeroGlossHost,
        )
    ) {
        return Color.Transparent
    }
    if (!enabled) {
        val resolvedTokens = stateTokens ?: ThemedControlStateTokens.resolve(
            look = resolvedLook,
            colorScheme = colorScheme,
            highContrast = highContrast,
        )
        return resolvedTokens.hudDisabledContainerColor
    }
    return hudChipSolidBackgroundColor(
        isActive = isActive,
        activeBaseBg = activeBaseBg,
        resolvedLook = resolvedLook,
        colorScheme = colorScheme,
    )
}

fun hudChipBorder(
    showStatefulActiveCue: Boolean,
    navChrome: NavChrome,
    resolvedLook: ResolvedLook,
    chipBorderColor: Color,
    activeCueColor: Color,
): BorderStroke? = if (
    resolvedLook.retroControlBevel.enabled ||
    navChrome == NavChrome.WINAMP_CLASSIC ||
    navChrome == NavChrome.WIN95_CLASSIC
) {
    null
} else if (showStatefulActiveCue) {
    when (navChrome) {
        NavChrome.TOP_PIVOT -> resolvedLook.borderStroke(color = chipBorderColor, width = 1.dp)

        NavChrome.LCARS_SPLIT_FRAME -> resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.hudChipActiveBorderWidth,
            enforceContrast = false,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        NavChrome.CYBERPUNK,
        -> resolvedLook.borderStroke(color = activeCueColor, width = resolvedLook.hudChipActiveBorderWidth)
    }
} else {
    when {
        resolvedLook.look.card == CardStyle.TONAL && !resolvedLook.highContrast -> null

        resolvedLook.look.card == CardStyle.CAP -> resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.lcars.hudSurfaceBorderWidth,
            enforceContrast = false,
        )

        else -> resolvedLook.borderStroke(
            color = chipBorderColor,
            width = resolvedLook.controlBorderWidth.coerceAtLeast(0.75.dp),
        )
    }
}

val HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH: Dp = 1.5.dp

/**
 * Resolves the wider inner dark-gap separator [BorderStroke] for dual-ring HUD chips
 * (such as active LCARS chips and the voice push-to-talk pill).
 *
 * Returns `null` when [enabled] is `false`, [effectiveBorder] is `null`, [separatorColor] is
 * `null`, or [showStatefulActiveCue] is enabled for a non-LCARS [navChrome] layout.
 */
fun hudChipDualRingSeparatorBorder(
    enabled: Boolean,
    showStatefulActiveCue: Boolean,
    navChrome: NavChrome,
    resolvedLook: ResolvedLook,
    effectiveBorder: BorderStroke?,
    separatorColor: Color?,
): BorderStroke? = if (
    enabled &&
    (!showStatefulActiveCue || navChrome == NavChrome.LCARS_SPLIT_FRAME) &&
    effectiveBorder != null &&
    separatorColor != null
) {
    resolvedLook.borderStroke(
        color = separatorColor,
        width = effectiveBorder.width + HUD_CHIP_DUAL_RING_SEPARATOR_WIDTH,
        enforceContrast = false,
    )
} else {
    null
}

/**
 * Resolves the corner radius passed to [resolveMacAquaHudChipGel] from a chip's [shape].
 *
 * Delegates to [resolveThemedSurfaceUniformCornerRadius] for [RectangleShape], [CircleShape],
 * and symmetric [CornerBasedShape] instances. Asymmetric [CornerBasedShape] instances use their
 * smallest corner radius so the gel fill never pulls away from sharper corners (paired with
 * `Modifier.clip(shape)` to trim more-rounded corners). Custom non-corner shapes fall back to
 * [fallback].
 */
fun resolveMacAquaHudChipCornerRadius(
    shape: Shape,
    fallback: Dp = 24.dp,
): Dp {
    resolveThemedSurfaceUniformCornerRadius(shape)?.let { return it }
    val asymmetric = resolveThemedSurfaceCornerRadii(shape) ?: return fallback
    return minOf(
        asymmetric.topStart,
        asymmetric.topEnd,
        asymmetric.bottomEnd,
        asymmetric.bottomStart,
    )
}

fun resolveMacAquaHudChipGel(
    accent: Color,
    preferredForeground: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    enabled: Boolean = true,
    highContrast: Boolean = false,
    glassEnabled: Boolean = true,
    cornerRadius: Dp = 24.dp,
    policy: MacAquaAccessibilityPolicy = MacAquaAccessibilityPolicy.from(
        highContrast = highContrast,
        glassEnabled = glassEnabled,
    ),
): MacAquaGelStyle {
    val resolved = resolveMacAquaGelStyle(
        containerColor = accent.copy(alpha = 1f),
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = preferredForeground,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = policy.textFloor,
        cornerRadius = cornerRadius,
        allowSpecular = policy.allowGelSpecular,
    )
    if (enabled) return resolved
    val disabledAlpha = if (policy.highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val disabledFloor = policy.chromeFloor
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val disabledBase = ColorContrast.blend(
        surfaceOpaque,
        resolved.base.copy(alpha = 1f),
        disabledAlpha,
    )
    return resolveMacAquaGelStyle(
        containerColor = disabledBase,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight.copy(alpha = specularHighlight.alpha * 0.55f),
        foreground = ColorContrast.blend(
            resolved.contentColor ?: colorScheme.onSurface,
            disabledBase,
            0.32f,
        ),
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = disabledFloor,
        cornerRadius = cornerRadius,
        allowSpecular = policy.allowGelSpecular,
    )
}
