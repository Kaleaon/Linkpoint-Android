package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.MetallicVariant
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.ShimmerEffect
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.theme.isContrastExemptBorder
import app.linkpoint.viewer.theme.resolvePaletteShimmerTokens
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

fun SurfaceTreatment.usesShaderBackdrop(): Boolean = this == SurfaceTreatment.FROSTED || this == SurfaceTreatment.GLOSS

/** Semantic visual emphasis variants for [ThemedButton]. */
enum class ThemedButtonVariant {
    PRIMARY,
    TONAL,
    OUTLINED,
    TEXT,
}

/**
 * Visual rule style for [ThemedHorizontalDivider] and [ThemedVerticalDivider].
 *
 * - [SINGLE]: Standard structural separator using the active pack's resolved `controlBorderWidth`
 *   (`1.dp` or `1.5.dp`) and WCAG-verified `headerDividerColor`.
 * - [DOUBLE_EDITORIAL]: Dual-rule editorial separator pairing a primary heavy rule with a
 *   secondary hairline rule (`0.5.dp`) separated by a `2.dp` gap, matching editorial headers.
 * - [SUBTLE]: Hairline-weight subtle divider preserving WCAG AA chrome contrast (`>= 3.0:1`)
 *   while stepping thickness down proportionally to the active pack's border weight.
 */
enum class ThemedDividerStyle {
    SINGLE,
    DOUBLE_EDITORIAL,
    SUBTLE,
}

@Immutable
data class ResolvedThemedDividerStyle(
    val color: Color,
    val thickness: Dp,
    val secondaryColor: Color,
    val secondaryThickness: Dp,
    val doubleRuleGap: Dp = 2.dp,
    val isEtchedBevel: Boolean = false,
)

private const val HIGH_CONTRAST_DIVIDER_CHROME_FLOOR = 4.5

fun resolveThemedDividerStyle(
    look: ResolvedLook,
    style: ThemedDividerStyle = ThemedDividerStyle.SINGLE,
    surfaceColor: Color = look.cardSurface,
    highContrast: Boolean = false,
): ResolvedThemedDividerStyle {
    val effectiveHighContrast = highContrast || look.highContrast
    val chromeFloor = if (effectiveHighContrast) HIGH_CONTRAST_DIVIDER_CHROME_FLOOR else ColorContrast.WCAG_AA_CHROME
    val bgRef = when {
        surfaceColor == Color.Transparent || surfaceColor == Color.Unspecified || surfaceColor.alpha <= 0f ->
            look.cardContrastSurface.copy(alpha = 1f)

        surfaceColor.alpha < 1f ->
            ColorContrast.blend(look.panelSurface.copy(alpha = 1f), surfaceColor, surfaceColor.alpha)

        else -> surfaceColor
    }
    val verifiedColor = ColorContrast.ensureMinContrast(
        look.headerDividerColor,
        bgRef,
        chromeFloor,
    )
    val baseThickness = if (effectiveHighContrast) {
        look.controlBorderWidth.coerceAtLeast(2.dp)
    } else {
        look.controlBorderWidth
    }
    return when (style) {
        ThemedDividerStyle.SINGLE -> ResolvedThemedDividerStyle(
            color = verifiedColor,
            thickness = baseThickness,
            secondaryColor = verifiedColor,
            secondaryThickness = baseThickness,
            isEtchedBevel = look.usesRetroBevelChrome() && !effectiveHighContrast,
        )

        ThemedDividerStyle.DOUBLE_EDITORIAL -> {
            val primaryColor = ColorContrast.ensureMinContrast(
                look.cardContentColor,
                bgRef,
                chromeFloor,
            )
            ResolvedThemedDividerStyle(
                color = primaryColor,
                thickness = (baseThickness * 1.5f).coerceAtLeast(1.5.dp),
                secondaryColor = verifiedColor,
                secondaryThickness = if (effectiveHighContrast || look.usesWireframeHudChrome) baseThickness else 0.5.dp,
                doubleRuleGap = 2.dp,
            )
        }

        ThemedDividerStyle.SUBTLE -> {
            val subtleThickness = if (effectiveHighContrast || look.usesWireframeHudChrome) {
                baseThickness
            } else {
                (baseThickness * 0.5f).coerceAtLeast(0.5.dp)
            }
            ResolvedThemedDividerStyle(
                color = verifiedColor,
                thickness = subtleThickness,
                secondaryColor = verifiedColor,
                secondaryThickness = subtleThickness,
            )
        }
    }
}

@Immutable
data class ResolvedEtchedDividerColors(
    val outerDark: Color,
    val outerLight: Color,
)

/**
 * Resolves etched 3D divider groove colors from [resolveBevel3DColors], calibrating the primary
 * visible bevel edge (`outerLight` on dark themes, `outerDark` on light themes) so it meets
 * [ColorContrast.chromeFloor] (`3.0:1` standard, `4.5:1` high contrast) across `surface`,
 * `surfaceContainer`, `surfaceContainerHigh`, and `surfaceContainerHighest`.
 */
fun resolveEtchedDividerColors(
    isLight: Boolean,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    highContrast: Boolean = false,
): ResolvedEtchedDividerColors {
    val bevelColors = resolveBevel3DColors(
        isLight = isLight,
        specularHighlight = specularHighlight,
        surfaceBright = colorScheme.surfaceBright,
        scrim = colorScheme.scrim,
    )
    val surfaces = listOf(
        colorScheme.surface,
        colorScheme.surfaceContainer,
        colorScheme.surfaceContainerHigh,
        colorScheme.surfaceContainerHighest,
    ).map { it.copy(alpha = 1f) }
    val floor = ColorContrast.chromeFloor(highContrast)
    return if (isLight) {
        val calibratedDark = if (surfaces.all { ColorContrast.contrastRatio(bevelColors.outerDark.compositeOver(it), it) >= floor }) {
            bevelColors.outerDark
        } else {
            ColorContrast.ensureMinContrastAgainstAll(bevelColors.outerDark, surfaces, floor)
        }
        ResolvedEtchedDividerColors(
            outerDark = calibratedDark,
            outerLight = bevelColors.outerLight,
        )
    } else {
        val calibratedLight = if (surfaces.all { ColorContrast.contrastRatio(bevelColors.outerLight.compositeOver(it), it) >= floor }) {
            bevelColors.outerLight
        } else {
            ColorContrast.ensureMinContrastAgainstAll(bevelColors.outerLight, surfaces, floor)
        }
        ResolvedEtchedDividerColors(
            outerDark = bevelColors.outerDark,
            outerLight = calibratedLight,
        )
    }
}

/**
 * Semantic container role for [ThemedSurface], mapping to [ResolvedLook] shape, surface color,
 * border, and elevation tokens without imposing `ColumnScope` or card accent bars.
 */
enum class ThemedSurfaceRole {
    CARD,
    TILE,
    BADGE,
    PANEL,
    VIEWPORT_OVERLAY,
}

@Immutable
data class ThemedSurfaceStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
) {
    val elevation: Dp
        get() = shadowElevation
}

@Immutable
data class ThemedButtonGlossStyle(
    val highlightColor: Color,
    val sheenPeak: Float,
    val sheenFloor: Float,
    val topEdgeAlpha: Float,
)

fun resolveThemedButtonGlossStyle(
    glossBase: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    glassEnabled: Boolean = true,
): ThemedButtonGlossStyle {
    val highlightColor = ColorContrast.specularHighlightFor(colorScheme, extra)
    val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(glossBase))
    val sheenPeak = if (glassEnabled) upperPeak else upperPeak * 0.75f
    val sheenFloor = sheenPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
    val topEdgeAlpha = (sheenPeak * 1.8f).coerceAtMost(ColorContrast.AERO_GLOSS_LIGHT_PEAK * 1.8f)
    return ThemedButtonGlossStyle(
        highlightColor = highlightColor,
        sheenPeak = sheenPeak,
        sheenFloor = sheenFloor,
        topEdgeAlpha = topEdgeAlpha,
    )
}

fun isNeutralSurfaceRoleColor(opaqueColor: Color, colorScheme: ColorScheme): Boolean = opaqueColor == colorScheme.surface.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerLowest.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerLow.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerHigh.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerHighest.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceVariant.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceDim.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceBright.copy(alpha = 1f) ||
    opaqueColor == colorScheme.background.copy(alpha = 1f)

internal fun isSemanticContainerRoleColor(opaqueColor: Color, colorScheme: ColorScheme): Boolean = opaqueColor == colorScheme.errorContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.primaryContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.secondaryContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.tertiaryContainer.copy(alpha = 1f)

internal fun resolveSteppedTonalCardContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    parentTonalTier: TonalSurfaceTier,
): Color = when (parentTonalTier) {
    TonalSurfaceTier.HIGH -> colorScheme.surfaceContainer
    TonalSurfaceTier.STANDARD -> colorScheme.surfaceContainerLow
    TonalSurfaceTier.BASE, TonalSurfaceTier.LOW, TonalSurfaceTier.HIGHEST -> look.cardSurface
}

internal fun resolveSteppedTonalTileContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    parentTonalTier: TonalSurfaceTier,
): Color = when (parentTonalTier) {
    TonalSurfaceTier.STANDARD -> colorScheme.surfaceContainerLow
    TonalSurfaceTier.BASE, TonalSurfaceTier.LOW, TonalSurfaceTier.HIGH, TonalSurfaceTier.HIGHEST -> look.tileSurface
}

internal fun resolveSteppedTonalBadgeContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    parentTonalTier: TonalSurfaceTier,
): Color = when (parentTonalTier) {
    TonalSurfaceTier.LOW -> colorScheme.surfaceContainer
    TonalSurfaceTier.BASE, TonalSurfaceTier.STANDARD, TonalSurfaceTier.HIGH, TonalSurfaceTier.HIGHEST -> look.sectionSurface
}

/**
 * Resolves the [TonalSurfaceTier] that a [ThemedSurface] or [ThemedCard] should provide to nested
 * descendants via [app.linkpoint.viewer.theme.LocalTonalContainerTier].
 */
fun resolveThemedSurfaceChildTonalTier(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole,
    containerColor: Color?,
    resolvedContainerColor: Color,
    parentTonalTier: TonalSurfaceTier,
): TonalSurfaceTier {
    if (look.look.card == CardStyle.TONAL && !look.highContrast) {
        when (role) {
            ThemedSurfaceRole.CARD -> {
                val stepped = resolveSteppedTonalCardContainerColor(look, colorScheme, parentTonalTier)
                if (containerColor == null || resolvedContainerColor == stepped) {
                    return when (parentTonalTier) {
                        TonalSurfaceTier.HIGH -> TonalSurfaceTier.STANDARD
                        TonalSurfaceTier.STANDARD -> TonalSurfaceTier.LOW
                        TonalSurfaceTier.BASE, TonalSurfaceTier.LOW, TonalSurfaceTier.HIGHEST -> TonalSurfaceTier.HIGH
                    }
                }
            }

            ThemedSurfaceRole.TILE -> {
                val stepped = resolveSteppedTonalTileContainerColor(look, colorScheme, parentTonalTier)
                if (containerColor == null || resolvedContainerColor == stepped) {
                    return when (parentTonalTier) {
                        TonalSurfaceTier.STANDARD -> TonalSurfaceTier.LOW
                        TonalSurfaceTier.BASE, TonalSurfaceTier.LOW, TonalSurfaceTier.HIGH, TonalSurfaceTier.HIGHEST -> TonalSurfaceTier.STANDARD
                    }
                }
            }

            ThemedSurfaceRole.BADGE -> {
                val stepped = resolveSteppedTonalBadgeContainerColor(look, colorScheme, parentTonalTier)
                if (containerColor == null || resolvedContainerColor == stepped) {
                    return when (parentTonalTier) {
                        TonalSurfaceTier.LOW -> TonalSurfaceTier.STANDARD
                        TonalSurfaceTier.BASE, TonalSurfaceTier.STANDARD, TonalSurfaceTier.HIGH, TonalSurfaceTier.HIGHEST -> TonalSurfaceTier.LOW
                    }
                }
            }

            ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> Unit
        }
    }
    return resolveTonalSurfaceTier(
        containerColor = resolvedContainerColor,
        colorScheme = colorScheme,
        fallback = parentTonalTier,
    )
}

fun resolveThemedSurfaceStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    allowBorderlessInBrutalist: Boolean = false,
    elevation: Dp? = null,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    allowNeutralCardFillNormalization: Boolean = true,
    parentTonalTier: TonalSurfaceTier = TonalSurfaceTier.BASE,
): ThemedSurfaceStyle {
    val resolvedShape = shape ?: when (role) {
        ThemedSurfaceRole.CARD -> look.cardShape
        ThemedSurfaceRole.TILE -> look.tileShape
        ThemedSurfaceRole.BADGE -> look.badgeShape
        ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.panelShape
    }
    val resolvedContainer = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = role,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
        parentTonalTier = parentTonalTier,
    )
    val usesDefaultCardSurface = role == ThemedSurfaceRole.CARD &&
        (containerColor == null || resolvedContainer != containerColor) &&
        resolvedContainer == look.cardSurface
    val contrastBg = when {
        resolvedContainer == Color.Transparent -> colorScheme.surface
        resolvedContainer.alpha < 1f -> resolvedContainer.compositeOver(colorScheme.surface)
        else -> resolvedContainer
    }
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS && resolvedContainer != Color.Transparent
    val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN && resolvedContainer != Color.Transparent
    val resolvedContent = contentColor ?: when {
        isGloss -> {
            val glossHighlight = ColorContrast.specularHighlightFor(colorScheme)
            ColorContrast.bestOnGlossedColor(
                base = contrastBg,
                highlight = glossHighlight,
                preferred = if (usesDefaultCardSurface) {
                    look.cardContentColor
                } else {
                    colorScheme.onSurface
                },
                alternate = colorScheme.onBackground,
                minRatio = look.textFloor,
            )
        }

        isAquaPorcelain -> {
            val isLightBackdrop = ColorContrast.isLightSurface(contrastBg)
            val porcelainHighlight = ColorContrast.aquaPorcelainHighlightFor(
                colorScheme = colorScheme,
                isLightBackdrop = isLightBackdrop,
                specularHighlight = look.specularHighlight,
            )
            ColorContrast.bestOnAquaPorcelainColor(
                base = contrastBg,
                highlight = porcelainHighlight,
                shadow = colorScheme.scrim,
                preferred = if (usesDefaultCardSurface) {
                    look.cardContentColor
                } else {
                    colorScheme.onSurface
                },
                alternate = colorScheme.onBackground,
                isLightBackdrop = isLightBackdrop,
                minRatio = look.textFloor,
            )
        }

        usesDefaultCardSurface -> look.cardContentColor

        else -> ColorContrast.ensureMinContrast(
            colorScheme.onSurface,
            contrastBg,
            look.textFloor,
        )
    }
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val suppressCallerBorder = shouldSuppressSurfaceRoleBorder(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
        containerColor = resolvedContainer,
        allowSurfaceTreatment = allowSurfaceTreatment,
        borderColor = borderColor,
        colorScheme = colorScheme,
    )
    val effectiveBorder = if (suppressCallerBorder) {
        null
    } else {
        border?.let { stroke ->
            val solidColor = (stroke.brush as? SolidColor)?.value
            if (solidColor != null && !isContrastExemptBorder(stroke)) {
                val clampedColor = look.resolveInteractiveBorderColor(
                    color = solidColor,
                    containerColor = contrastBg,
                    clampOpaque = true,
                )
                if (clampedColor != solidColor) {
                    look.borderStroke(
                        color = clampedColor,
                        width = stroke.width,
                        enforceContrast = false,
                    )
                } else {
                    stroke
                }
            } else {
                stroke
            }
        } ?: borderColor?.let {
            look.borderStroke(
                color = it,
                containerColor = contrastBg,
                clampOpaque = true,
            )
        }
    }
    val enforceDefaultBorder = useDefaultBorder ||
        (look.usesWireframeChromePolicy && !allowBorderlessInBrutalist)
    val resolvedBorder = effectiveBorder ?: if (enforceDefaultBorder) defaultBorder else null
    val resolvedTonalElevation = if (look.overlayShadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        tonalElevation ?: elevation ?: when (role) {
            ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.cardTonalElevation

            ThemedSurfaceRole.TILE -> if (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
            ) {
                look.cardTonalElevation
            } else {
                0.dp
            }

            ThemedSurfaceRole.BADGE -> 0.dp
        }
    }
    val resolvedShadowElevation = if (look.overlayShadowPolicy == ShadowPolicy.NONE) {
        0.dp
    } else {
        shadowElevation ?: elevation ?: when (role) {
            ThemedSurfaceRole.CARD, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.cardShadowElevation

            ThemedSurfaceRole.TILE -> if (
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS ||
                look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
            ) {
                look.cardShadowElevation
            } else {
                0.dp
            }

            ThemedSurfaceRole.BADGE -> 0.dp
        }
    }
    return ThemedSurfaceStyle(
        shape = resolvedShape,
        containerColor = resolvedContainer,
        contentColor = resolvedContent,
        border = resolvedBorder,
        tonalElevation = resolvedTonalElevation,
        shadowElevation = resolvedShadowElevation,
    )
}

fun bevelThicknessFor(look: ResolvedLook, layout: LayoutPack): Dp = when {
    look.retroControlBevel.enabled -> look.retroControlBevel.thickness
    LookResolver.isSharpBevel(layout) -> 2.dp
    else -> 1.5.dp
}

fun resolveThemedSurfaceTonalElevation(
    look: ResolvedLook,
    styleElevation: Dp = look.cardTonalElevation,
    tonalElevation: Dp? = null,
    useShaderBackdrop: Boolean = false,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.overlayShadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> tonalElevation ?: styleElevation
}

fun resolveThemedSurfaceShadowElevation(
    look: ResolvedLook,
    styleElevation: Dp = look.cardShadowElevation,
    shadowElevation: Dp? = null,
    useShaderBackdrop: Boolean = false,
): Dp = when {
    useShaderBackdrop -> 0.dp
    look.overlayShadowPolicy == ShadowPolicy.NONE -> 0.dp
    else -> shadowElevation ?: styleElevation
}

private fun preferredAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): Color = when {
    accent == colorScheme.primary -> colorScheme.onPrimary
    accent == colorScheme.secondary -> colorScheme.onSecondary
    accent == colorScheme.tertiary -> colorScheme.onTertiary
    accent == colorScheme.error -> colorScheme.onError
    extra != null && accent == extra.ok -> extra.onOk
    extra != null && accent == extra.warn -> extra.onWarn
    extra != null && accent == extra.info -> extra.onInfo
    extra != null && accent == extra.badge -> extra.onBadge
    else -> colorScheme.onPrimary
}

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) foreground color on top of an active [accent] fill
 * (shared by [ThemedHudChip] and [ThemedToolPanel] sweep headers), preferring the matched
 * semantic on-colour for both Material [ColorScheme] and [LinkpointColors] accent slots.
 */
fun activeAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.bestOnColor(
    container = accent,
    preferred = preferredAccentForeground(accent, colorScheme, extra),
    alternate = colorScheme.onSurface,
    minRatio = minRatio,
)

/**
 * Computes a WCAG 2.2 AA (>= 4.5:1) foreground color on top of a Frutiger Aero glossed [accent]
 * fill against both the raw [accent] and [ColorContrast.aeroGlossCompositedSurface].
 */
fun activeGlossedAccentForeground(
    accent: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
): Color = ColorContrast.bestOnGlossedColor(
    base = accent,
    highlight = ColorContrast.specularHighlightFor(colorScheme, extra),
    preferred = preferredAccentForeground(accent, colorScheme, extra),
    alternate = colorScheme.onSurface,
    minRatio = minRatio,
)

/**
 * Computes the header title/icon foreground and effective header container background for
 * [ThemedToolPanel] across all [NavChrome] layout packs by delegating to [LookResolver.headerColorsFor].
 */
fun panelHeaderColors(
    navChrome: NavChrome,
    accentColor: Color,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    highContrast: Boolean = false,
): Pair<Color, Color> {
    val pack = LayoutPacks.ALL.firstOrNull { it.navChrome == navChrome } ?: LayoutPacks.DEFAULT
    return LookResolver.headerColorsFor(pack, accentColor, colorScheme, extra, highContrast = highContrast)
}

/**
 * Resolved metallic hairline and stepped corner styling for Art Deco chrome.
 *
 * When [useGradient] is `true`, [gradientStops] holds the specular stops derived from
 * [MetallicEffect.gradient]. When reduced motion or high-contrast accessibility mode is
 * active (or the palette has no enabled metallic effect), [useGradient] is `false` and
 * callers render with [solidColor] directly.
 */
@Immutable
data class ArtDecoMetallicStyle(
    val useGradient: Boolean,
    val solidColor: Color,
    val subtleColor: Color,
    val gradientStops: List<Color>,
    val variant: MetallicVariant?,
    val intensity: Float,
    // Calibrated solid perimeter when the frame replaces a functional surface border.
    val perimeterColor: Color? = null,
    val shimmerEnabled: Boolean = false,
    val shimmerSpeed: Float = 0f,
    val shimmerIntensity: Float = 0f,
    val shimmerAngleDegrees: Float = 90f,
    val shimmerHighlightColor: Color = solidColor,
) {
    /**
     * Computes contrast-calibrated `(offset, color)` gradient stops for the specular shimmer sweep
     * at normalized [shimmerPhase] in `[0f, 1f)`.
     */
    fun shimmerSweepStops(shimmerPhase: Float): List<Pair<Float, Color>> {
        val phase = if (shimmerPhase.isFinite()) ((shimmerPhase % 1f) + 1f) % 1f else 0f
        val shadow = gradientStops.firstOrNull() ?: solidColor
        val base = gradientStops.getOrElse(1) { solidColor }
        val highlight = gradientStops.getOrElse(2) { base }
        val peak = (0.15f + phase * 0.70f).coerceIn(0.10f, 0.90f)
        val band = (0.10f + 0.12f * shimmerIntensity.coerceIn(0f, 1f)).coerceIn(0.08f, 0.22f)
        val leftShoulder = (peak - band).coerceAtLeast(0.02f)
        val rightShoulder = (peak + band).coerceAtMost(0.98f)
        return listOf(
            0f to shadow,
            leftShoulder to base,
            peak to shimmerHighlightColor,
            rightShoulder to highlight,
            1f to base,
        )
    }

    /** Builds a linear [Brush] across `(0, 0) -> (width, height)` or a [SolidColor] fallback. */
    fun strokeBrush(size: Size): Brush = strokeBrush(size, shimmerPhase = 0f)

    /**
     * Builds an angled linear [Brush] across [size], applying the contrast-calibrated specular
     * shimmer sweep at [shimmerPhase] when [shimmerEnabled] and [useGradient] are active.
     */
    fun strokeBrush(size: Size, shimmerPhase: Float): Brush {
        if (!useGradient || gradientStops.size < 2) return SolidColor(solidColor)
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        if (!shimmerEnabled) {
            return Brush.linearGradient(
                colors = gradientStops,
                start = Offset.Zero,
                end = Offset(w, h),
            )
        }
        val radians = shimmerAngleDegrees.toDouble() * PI / 180.0
        val dx = sin(radians).toFloat()
        val dy = -cos(radians).toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val halfSpan = ((abs(dx) * w + abs(dy) * h) / 2f).coerceAtLeast(1f)
        return Brush.linearGradient(
            colorStops = shimmerSweepStops(shimmerPhase).toTypedArray(),
            start = Offset(cx - dx * halfSpan, cy - dy * halfSpan),
            end = Offset(cx + dx * halfSpan, cy + dy * halfSpan),
        )
    }

    /** Builds a horizontal [Brush] across `(0, 0) -> (width, 0)` or a [SolidColor] fallback. */
    fun horizontalBrush(width: Float): Brush = horizontalBrush(width, shimmerPhase = 0f)

    /**
     * Builds a horizontal [Brush] across `(0, 0) -> (width, 0)`, applying the contrast-calibrated
     * specular shimmer sweep at [shimmerPhase] when [shimmerEnabled] and [useGradient] are active.
     */
    fun horizontalBrush(width: Float, shimmerPhase: Float): Brush {
        if (!useGradient || gradientStops.size < 2) return SolidColor(solidColor)
        val w = width.coerceAtLeast(1f)
        if (!shimmerEnabled) {
            return Brush.horizontalGradient(
                colors = gradientStops,
                startX = 0f,
                endX = w,
            )
        }
        val radians = shimmerAngleDegrees.toDouble() * PI / 180.0
        val normalizedPhase = if (shimmerPhase.isFinite()) ((shimmerPhase % 1f) + 1f) % 1f else 0f
        val effectivePhase = if (sin(radians) < 0.0) 1f - normalizedPhase else normalizedPhase
        return Brush.horizontalGradient(
            colorStops = shimmerSweepStops(effectivePhase).toTypedArray(),
            startX = 0f,
            endX = w,
        )
    }
}

/**
 * Pure, JVM-testable resolver translating a palette's [MetallicEffect] into Art Deco chrome
 * colors and gradient stops, degrading gracefully to solid accent gold when [reducedMotion]
 * or [highContrast] is enabled, or to solid [fallbackAccent] when [isFocused] is `false`.
 *
 * When [surfaceBackground] is non-null, specified, and visible (`alpha > 0f`):
 * - For opaque surfaces (`alpha >= 1f`), `solidColor`, `subtleColor` (after compositing its
 *   preferred alpha over [surfaceBackground]), every stop in `gradientStops`, and an opaque
 *   `perimeterColor` are calibrated to meet [ColorContrast.WCAG_AA_CHROME] (3.0:1) in standard
 *   mode or [ColorContrast.WCAG_AA_TEXT] (4.5:1) when [highContrast] is `true`.
 * - For translucent surfaces (`0f < alpha < 1f`), `solidColor`, `subtleColor` (after compositing
 *   its preferred alpha over `surfaceBackground.copy(alpha = 1f)`), every stop in `gradientStops`,
 *   and an opaque `perimeterColor` are calibrated against [surfaceBackground] composited over both
 *   [ColorContrast.BLACK] and [ColorContrast.WHITE] using
 *   [ColorContrast.ensureMinContrastAgainstAll] at the active contrast floor. In standard mode,
 *   multi-stop metallic gradients remain enabled when [metallic] is active and [reducedMotion] is
 *   `false`. When [highContrast] is `true`, that calibrated `perimeterColor` is applied to
 *   `solidColor`, `subtleColor`, and `gradientStops`, with `useGradient = false`.
 * - `null`, [Color.Unspecified], and fully transparent (`alpha <= 0f`) surfaces are ignored so
 *   raw accent/metallic colors are preserved without coercing transparent surfaces to black.
 */
fun resolveArtDecoMetallicStyle(
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
    isFocused: Boolean = true,
    surfaceBackground: Color? = null,
    shimmer: ShimmerEffect? = null,
): ArtDecoMetallicStyle {
    val visibleSurface = surfaceBackground?.takeIf { it != Color.Unspecified && it.alpha > 0f }
    val opaqueSurface = visibleSurface?.copy(alpha = 1f)
    val translucentBackgrounds = visibleSurface?.takeIf { it.alpha < 1f }?.let { surface ->
        listOf(
            ColorContrast.compositeOver(surface, ColorContrast.BLACK),
            ColorContrast.compositeOver(surface, ColorContrast.WHITE),
        )
    }
    val contrastFloor = if (highContrast) ColorContrast.WCAG_AA_TEXT else ColorContrast.WCAG_AA_CHROME
    fun calibrate(color: Color): Color = when {
        translucentBackgrounds != null && opaqueSurface != null -> {
            ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.compositeOver(color, opaqueSurface),
                backgrounds = translucentBackgrounds,
                minRatio = contrastFloor,
            )
        }

        opaqueSurface != null -> {
            ColorContrast.ensureMinContrast(
                fg = ColorContrast.compositeOver(color, opaqueSurface),
                bg = opaqueSurface,
                minRatio = contrastFloor,
            )
        }

        else -> color
    }

    fun applyPerimeter(style: ArtDecoMetallicStyle): ArtDecoMetallicStyle {
        val surface = opaqueSurface ?: return style
        val backgrounds = translucentBackgrounds ?: listOf(surface)
        val perimeter = ColorContrast.ensureMinContrastAgainstAll(
            fg = style.solidColor.copy(alpha = 1f),
            backgrounds = backgrounds,
            minRatio = contrastFloor,
        ).copy(alpha = 1f)
        return if (highContrast) {
            style.copy(
                solidColor = perimeter,
                subtleColor = perimeter,
                useGradient = false,
                gradientStops = listOf(perimeter),
                perimeterColor = perimeter,
                shimmerEnabled = false,
                shimmerSpeed = 0f,
                shimmerIntensity = 0f,
                shimmerHighlightColor = perimeter,
            )
        } else {
            style.copy(perimeterColor = perimeter)
        }
    }

    val active = metallic?.takeIf { it.enabled && isFocused }
    if (active == null) {
        val solidColor = calibrate(fallbackAccent)
        val rawSubtle = if (highContrast) {
            fallbackAccent
        } else {
            fallbackAccent.copy(alpha = (fallbackAccent.alpha * 0.55f).coerceIn(0f, 1f))
        }
        val subtleColor = if (highContrast) solidColor else calibrate(rawSubtle)
        return applyPerimeter(
            ArtDecoMetallicStyle(
                useGradient = false,
                solidColor = solidColor,
                subtleColor = subtleColor,
                gradientStops = listOf(solidColor),
                variant = null,
                intensity = 0f,
            ),
        )
    }

    val clampedIntensity = active.intensity.coerceIn(0f, 1f)
    val rawBaseColor = Color(active.gradient.base)
    val baseColor = calibrate(rawBaseColor)
    val useGradient = !reducedMotion && !highContrast && clampedIntensity > 0f
    val stops = if (useGradient) {
        listOf(
            calibrate(Color(active.gradient.shadow)),
            baseColor,
            calibrate(Color(active.gradient.highlight)),
            calibrate(Color(active.gradient.shimmer)),
            baseColor,
        )
    } else {
        listOf(baseColor)
    }
    val subtleColor = if (highContrast) {
        baseColor
    } else {
        val preferredSubtle = rawBaseColor.copy(
            alpha = (0.45f + 0.35f * clampedIntensity).coerceIn(0.45f, 0.85f),
        )
        calibrate(preferredSubtle)
    }

    val resolvedShimmer = if (useGradient) {
        resolvePaletteShimmerTokens(shimmer = shimmer, highContrast = highContrast)
    } else {
        resolvePaletteShimmerTokens(shimmer = null, highContrast = highContrast)
    }
    val shimmerHighlightColor = if (resolvedShimmer.enabled) {
        val rawShimmerHighlight = ColorContrast.blend(
            a = rawBaseColor,
            b = Color(active.gradient.shimmer),
            fraction = resolvedShimmer.intensity.coerceIn(0f, 1f),
        )
        calibrate(rawShimmerHighlight)
    } else {
        baseColor
    }

    return applyPerimeter(
        ArtDecoMetallicStyle(
            useGradient = useGradient,
            solidColor = baseColor,
            subtleColor = subtleColor,
            gradientStops = stops,
            variant = active.variant,
            intensity = clampedIntensity,
            shimmerEnabled = resolvedShimmer.enabled,
            shimmerSpeed = resolvedShimmer.speed,
            shimmerIntensity = resolvedShimmer.intensity,
            shimmerAngleDegrees = if (resolvedShimmer.enabled) resolvedShimmer.angleDegrees else 90f,
            shimmerHighlightColor = shimmerHighlightColor,
        ),
    )
}
