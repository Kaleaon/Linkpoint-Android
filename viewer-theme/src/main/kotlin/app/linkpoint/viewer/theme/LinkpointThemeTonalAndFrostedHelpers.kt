package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Material 3 tonal surface container tier for the enclosing host container.
 *
 * Used with [LocalTonalContainerTier] so borderless [CardStyle.TONAL] cards nested inside
 * `surfaceContainerHigh` modals, sheets, tool panels, and floating windows step inward to
 * `surfaceContainer` (and nested cards-in-cards step to `surfaceContainerLow`) instead of
 * blending at 1.00:1 contrast against their parent host.
 */
enum class TonalSurfaceTier {
    BASE,
    LOW,
    STANDARD,
    HIGH,
    HIGHEST,
}

/**
 * Active [TonalSurfaceTier] of the enclosing container surface.
 *
 * Defaults to [TonalSurfaceTier.BASE] on top-level `surface` canvases. Modal and panel hosts
 * provide [TonalSurfaceTier.HIGH] when rendering on `surfaceContainerHigh`, and cards/surfaces
 * propagate their resolved child tier to nested content.
 */
val LocalTonalContainerTier = staticCompositionLocalOf { TonalSurfaceTier.BASE }

/**
 * Maps an opaque container [Color] to its corresponding [TonalSurfaceTier] in [colorScheme],
 * returning [fallback] for transparent, unspecified, or non-neutral semantic container fills.
 */
fun resolveTonalSurfaceTier(
    containerColor: Color,
    colorScheme: ColorScheme,
    fallback: TonalSurfaceTier = TonalSurfaceTier.BASE,
): TonalSurfaceTier {
    if (containerColor == Color.Transparent || containerColor == Color.Unspecified) return fallback
    val opaque = containerColor.copy(alpha = 1f)
    return when (opaque) {
        colorScheme.surfaceContainerHigh.copy(alpha = 1f) -> TonalSurfaceTier.HIGH

        colorScheme.surfaceContainer.copy(alpha = 1f) -> TonalSurfaceTier.STANDARD

        colorScheme.surfaceContainerLow.copy(alpha = 1f) -> TonalSurfaceTier.LOW

        colorScheme.surfaceContainerHighest.copy(alpha = 1f) -> TonalSurfaceTier.HIGHEST

        colorScheme.surface.copy(alpha = 1f),
        colorScheme.surfaceContainerLowest.copy(alpha = 1f),
        colorScheme.background.copy(alpha = 1f),
        -> TonalSurfaceTier.BASE

        else -> fallback
    }
}

/**
 * Resolves the primary foreground ink color for text/icons rendered inside a frosted glass host,
 * returning [ResolvedLook.liquidGlassForeground] when [isFrosted] is `true` and [fallback]
 * otherwise.
 */
fun resolveFrostedPrimaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassForeground else fallback

/**
 * Resolves the secondary foreground ink color for subtitles/metadata rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassSecondaryForeground] when [isFrosted] is `true`
 * and [fallback] otherwise.
 */
fun resolveFrostedSecondaryInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = if (isFrosted) look.liquidGlassSecondaryForeground else fallback

/**
 * Resolves an accent foreground ink color for emphasized titles/icons rendered inside a frosted
 * glass host, returning [ResolvedLook.liquidGlassAccentForeground] when [isFrosted] is `true`
 * and [fallback] otherwise. When a custom [preferred] accent differs from `colorScheme.primary`
 * and a [colorScheme] is supplied, validates it against the frosted card composite envelope via
 * [ColorContrast.ensureMinContrastAgainstAll].
 */
fun resolveFrostedAccentInk(
    isFrosted: Boolean,
    look: ResolvedLook,
    fallback: Color,
    preferred: Color = Color.Unspecified,
    colorScheme: ColorScheme? = null,
    isLight: Boolean = false,
): Color {
    if (!isFrosted) return fallback
    if (preferred == Color.Unspecified || colorScheme == null || preferred == colorScheme.primary) {
        return look.liquidGlassAccentForeground
    }
    val baseTint = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)
    val envelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = baseTint,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        minTextContrast = look.textFloor,
    )
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = preferred,
        backgrounds = envelope,
        minRatio = look.textFloor,
    )
}

/**
 * Returns a lightweight tonal inset fill for child tiles/cards nested inside an active frosted
 * glass host, keeping them visually distinguishable from the parent glass surface without
 * stacking a second shader pass or degrading WCAG AA text contrast.
 */
fun resolveFrostedInsetContainerColor(
    colorScheme: ColorScheme,
    isLight: Boolean,
): Color = colorScheme.surfaceContainerLowest.copy(alpha = if (isLight) 0.20f else 0.18f)

/**
 * Computes a contrast-verified color for a 1.dp hairline inset border rendered inside an active
 * frosted glass host, ensuring at least [minChromeContrast] (WCAG 2.2 AA `>= 3.0:1`, or `>= 4.5:1`
 * in high contrast) against every sample in the frosted composite envelope as well as the nested
 * inset container fill composited over that envelope.
 */
fun resolveFrostedInsetBorderColor(
    rawBorderColor: Color,
    colorScheme: ColorScheme,
    baseSurface: Color,
    isLight: Boolean,
    highlight: Color = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight),
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): Color {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val insetFill = resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight)
    val baseEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = opaqueBase,
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = minTextContrast,
    )
    val surfaceHighOpaque = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    val surfaceHighEnvelope = if (
        surfaceHighOpaque != opaqueBase &&
        ColorContrast.isLightSurface(surfaceHighOpaque) == isLight
    ) {
        ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = surfaceHighOpaque,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
            minTextContrast = minTextContrast,
        )
    } else {
        emptyList()
    }
    val hostEnvelope = (baseEnvelope + surfaceHighEnvelope).distinct()
    val insetEnvelope = hostEnvelope.map { bg -> ColorContrast.compositeOver(insetFill, bg) }
    val allBackgrounds = (hostEnvelope + insetEnvelope).distinct()
    val seedBorder = ColorContrast.blend(rawBorderColor.copy(alpha = 1f), opaqueBase, 0.35f)
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = seedBorder,
        backgrounds = allBackgrounds,
        minRatio = minChromeContrast,
    )
}

/**
 * Returns a single contrast-verified 1.dp hairline border for child tiles/cards nested inside an
 * active frosted glass host, avoiding a second rim shader while guaranteeing WCAG 2.2 AA chrome
 * contrast (`>= 3.0:1`, or `>= 4.5:1` in high contrast) against both the frosted composite
 * envelope and the nested inset fill.
 */
fun resolveFrostedInsetBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke {
    val rawBorderColor = if (look.liquidGlassRimBorder != Color.Unspecified) {
        look.liquidGlassRimBorder
    } else {
        colorScheme.outlineVariant
    }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val calibratedColor = resolveFrostedInsetBorderColor(
        rawBorderColor = rawBorderColor,
        colorScheme = colorScheme,
        baseSurface = look.cardContrastSurface,
        isLight = look.isLight,
        highlight = look.specularHighlight,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = look.textFloor,
        minChromeContrast = look.chromeFloor,
    )
    return LookResolver.borderStroke(color = calibratedColor, width = 1.dp)
}

/** Minimum effective font scale floor applied to responsive layout guards when Large Type is active. */
const val LARGE_TYPE_FONT_SCALE_FLOOR: Float = 1.35f

/**
 * Maximum translucent alpha permitted when tinting a surface with a `*Container` token.
 * Mid-alpha fills (`> 0.22f` and `< 1.0f`) composite into a luminance dead zone where neither
 * `on*Container` nor `onSurface`/`primary` meets WCAG 2.1 AA across all 128 palette modes.
 */
const val MAX_SUBTLE_CONTAINER_TINT_ALPHA: Float = 0.22f

/** Semantic container families backed by WCAG 2.1 AA contrast-verified pairs in [ColorScheme]. */
enum class ContainerTone {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    ERROR,
}

/** Opaque container/content color pair verified at >= 4.5:1 WCAG 2.1 AA contrast. */
@Immutable
data class ContrastSafeContainerColors(
    val container: Color,
    val content: Color,
)

/**
 * Returns an opaque, WCAG 2.1 AA contrast-verified `(container, content)` pair for
 * high-emphasis surfaces (active shell tabs, alert banners, status cards, and badges).
 */
fun ColorScheme.opaqueContainerColors(tone: ContainerTone): ContrastSafeContainerColors = when (tone) {
    ContainerTone.PRIMARY -> ContrastSafeContainerColors(
        container = primaryContainer.copy(alpha = 1f),
        content = onPrimaryContainer.copy(alpha = 1f),
    )

    ContainerTone.SECONDARY -> ContrastSafeContainerColors(
        container = secondaryContainer.copy(alpha = 1f),
        content = onSecondaryContainer.copy(alpha = 1f),
    )

    ContainerTone.TERTIARY -> ContrastSafeContainerColors(
        container = tertiaryContainer.copy(alpha = 1f),
        content = onTertiaryContainer.copy(alpha = 1f),
    )

    ContainerTone.ERROR -> ContrastSafeContainerColors(
        container = errorContainer.copy(alpha = 1f),
        content = onErrorContainer.copy(alpha = 1f),
    )
}

/**
 * Default target translucent alpha for inactive inline transcript search highlights.
 * Clamped downward per palette via [ColorScheme.searchHighlightColors] so both
 * [ColorScheme.onSurface] and [ColorScheme.onSurfaceVariant] text maintain >= 4.5:1 WCAG 2.1 AA
 * contrast across all four chat surfaces.
 */
const val DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA: Float = 0.25f

/**
 * Minimum translucent alpha that still produces a visually discernible inactive search highlight
 * before falling back to an opaque contrast-verified container/content pair.
 */
const val MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA: Float = 0.08f

/**
 * Contrast-verified color tokens for inline transcript search highlights.
 *
 * For inactive matches, [inactiveBackground] is normally a translucent tint derived from
 * [ColorScheme.secondary] with [inactiveForeground] set to [Color.Unspecified] so host text
 * colors (`onSurface`, `onSurfaceVariant`, or inline link color) stay intact at >= 4.5:1 WCAG 2.1 AA
 * contrast over `surface`, `surfaceContainerLow`, `surfaceContainer`, and `surfaceContainerHigh`.
 * When no visible translucent alpha meets 4.5:1, [inactiveBackground] and [inactiveForeground]
 * fall back to an opaque contrast-verified pair (`secondaryContainer` / `onSecondaryContainer`).
 */
@Immutable
data class SearchHighlightColors(
    val inactiveBackground: Color,
    val inactiveForeground: Color,
    val activeBackground: Color,
    val activeForeground: Color,
)

/**
 * Resolves pure-Kotlin contrast-verified active and inactive inline search highlight
 * colors across [ColorScheme.surface], [ColorScheme.surfaceContainerLow],
 * [ColorScheme.surfaceContainer], and [ColorScheme.surfaceContainerHigh].
 *
 * Uses [ColorContrast.textFloor] (`7.0:1` when [highContrast] is true, `4.5:1` otherwise).
 */
fun ColorScheme.searchHighlightColors(
    targetInactiveAlpha: Float = DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA,
    highContrast: Boolean = false,
): SearchHighlightColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    val activeBg = secondary.copy(alpha = 1f)
    val activeFg = if (ColorContrast.contrastRatio(onSecondary, activeBg) >= textFloor) {
        onSecondary.copy(alpha = 1f)
    } else {
        ColorContrast.bestOnColor(activeBg, onSecondary, onSurface, textFloor)
    }

    val cappedAlpha = targetInactiveAlpha.coerceIn(0f, DEFAULT_SEARCH_HIGHLIGHT_INACTIVE_ALPHA)
    val backdrops = listOf(surface, surfaceContainerLow, surfaceContainer, surfaceContainerHigh)
    val foregrounds = listOf(onSurface, onSurfaceVariant)

    fun meetsFloor(candidateAlpha: Float): Boolean {
        val tint = activeBg.copy(alpha = candidateAlpha)
        for (bg in backdrops) {
            val composited = ColorContrast.compositeOver(tint, bg)
            for (fg in foregrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < textFloor) {
                    return false
                }
            }
        }
        return true
    }

    val resolvedAlpha = when {
        cappedAlpha <= 0f -> 0f

        meetsFloor(cappedAlpha) -> cappedAlpha

        else -> {
            var lo = 0f
            var hi = cappedAlpha
            repeat(10) {
                val mid = (lo + hi) * 0.5f
                if (meetsFloor(mid)) lo = mid else hi = mid
            }
            lo
        }
    }

    val candidateTint = activeBg.copy(alpha = resolvedAlpha)
    return if (candidateTint.alpha >= MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA && meetsFloor(candidateTint.alpha)) {
        SearchHighlightColors(
            inactiveBackground = candidateTint,
            inactiveForeground = Color.Unspecified,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    } else {
        val fallback = opaqueContainerColors(ContainerTone.SECONDARY)
        val fallbackContent = if (ColorContrast.contrastRatio(fallback.content, fallback.container) >= textFloor) {
            fallback.content
        } else {
            ColorContrast.bestOnColor(fallback.container, fallback.content, onSurface, textFloor)
        }
        SearchHighlightColors(
            inactiveBackground = fallback.container,
            inactiveForeground = fallbackContent,
            activeBackground = activeBg,
            activeForeground = activeFg,
        )
    }
}

/**
 * Returns the effective font scale for responsive layout guards (scrollable nav bars,
 * adaptive side rail widths, collapsed header actions), applying a [LARGE_TYPE_FONT_SCALE_FLOOR]
 * floor when [largeTypeEnabled] is active while preserving higher Android OS font scales.
 */
fun effectiveFontScale(fontScale: Float, largeTypeEnabled: Boolean): Float = if (largeTypeEnabled) {
    maxOf(fontScale, LARGE_TYPE_FONT_SCALE_FLOOR)
} else {
    fontScale
}
