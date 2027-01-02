package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolved WCAG 2.2 AA foreground and chrome accent colors for [FrutigerAeroShell] active tabs,
 * inactive tabs, active dock underlines, and top bar header against peak-glossed containers.
 */
data class FrutigerAeroShellContrastColors(
    val activeTabForeground: Color,
    val inactiveTabForeground: Color,
    val headerTitleColor: Color,
    val headerSubtitleColor: Color,
    val railDividerColor: Color,
    val activeDockUnderlineColor: Color,
    val headerIconTint: Color,
    val activeTabGlossSurface: Color,
    val barGlossSurface: Color,
)

/**
 * Resolves WCAG 2.2 AA (or elevated high-contrast) foreground and chrome accent colors for
 * [FrutigerAeroShell] active tabs, inactive tabs, active dock underlines, and top bar header
 * against their worst-case peak-glossed containers.
 */
fun resolveFrutigerAeroShellContrastColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): FrutigerAeroShellContrastColors {
    val activeTabGlossSurface = ColorContrast.aeroGlossCompositedSurface(
        base = colorScheme.primaryContainer,
        highlight = specularHighlight,
    )
    val barGlossSurface = ColorContrast.aeroGlossCompositedSurface(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
    )
    val activeTabForeground = ColorContrast.bestOnGlossedColor(
        base = colorScheme.primaryContainer,
        highlight = specularHighlight,
        preferred = colorScheme.onPrimaryContainer,
        alternate = colorScheme.onSurface,
        minRatio = minTextContrast,
    )
    val inactiveTabForeground = ColorContrast.bestOnGlossedColor(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
        preferred = colorScheme.onSurfaceVariant,
        alternate = colorScheme.onSurface,
        minRatio = minTextContrast,
    )
    val headerTitleColor = ColorContrast.bestOnGlossedColor(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
        preferred = colorScheme.onSurface,
        alternate = colorScheme.onBackground,
        minRatio = minTextContrast,
    )
    val headerSubtitleColor = ColorContrast.bestOnGlossedColor(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
        preferred = colorScheme.onSurfaceVariant,
        alternate = colorScheme.onSurface,
        minRatio = minTextContrast,
    )
    val railDividerColor = ColorContrast.bestOnGlossedColor(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
        preferred = colorScheme.outlineVariant,
        alternate = colorScheme.outline,
        minRatio = minChromeContrast,
    )
    val activeDockUnderlineColor = ColorContrast.bestOnGlossedColor(
        base = colorScheme.primaryContainer,
        highlight = specularHighlight,
        preferred = colorScheme.primary,
        minRatio = minChromeContrast,
    )
    val headerIconTint = ColorContrast.bestOnGlossedColor(
        base = colorScheme.surfaceContainerHigh,
        highlight = specularHighlight,
        preferred = colorScheme.primary,
        minRatio = minChromeContrast,
    )
    return FrutigerAeroShellContrastColors(
        activeTabForeground = activeTabForeground,
        inactiveTabForeground = inactiveTabForeground,
        headerTitleColor = headerTitleColor,
        headerSubtitleColor = headerSubtitleColor,
        railDividerColor = railDividerColor,
        activeDockUnderlineColor = activeDockUnderlineColor,
        headerIconTint = headerIconTint,
        activeTabGlossSurface = activeTabGlossSurface,
        barGlossSurface = barGlossSurface,
    )
}

private const val PSP_XMB_BAR_GLASS_ALPHA = 0.82f
private const val PSP_XMB_BAR_REFRACTION = 0.95f
private const val PSP_XMB_ACTIVE_HALO_ALPHA = 0.24f
private val PSP_XMB_ACTIVE_HALO_FALLBACK_ALPHAS = floatArrayOf(0.20f, 0.16f, 0.12f, 0.08f, 0.04f)

@Immutable
data class PspXmbChromeColors(
    val primaryForeground: Color,
    val secondaryForeground: Color,
    val accentForeground: Color,
    val activeHaloColor: Color,
    val activeIconForeground: Color,
)

fun resolvePspXmbChromeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
): PspXmbChromeColors {
    val primaryForeground: Color
    val secondaryForeground: Color
    val accentForeground: Color
    if (glassEnabled) {
        primaryForeground = look.liquidGlassForeground
        secondaryForeground = look.liquidGlassSecondaryForeground
        accentForeground = look.liquidGlassAccentForeground
    } else {
        primaryForeground = colorScheme.onSurface
        secondaryForeground = colorScheme.onSurfaceVariant
        accentForeground = colorScheme.primary
    }

    val minIconContrast = ColorContrast.textFloor(look.highContrast)
    val opaqueBarSurface = colorScheme.surfaceContainerLow.copy(alpha = 1f)
    val barBackdrops = if (glassEnabled && !look.highContrast) {
        ColorContrast.frostedControlCompositeEnvelopeForContrast(
            baseSurface = opaqueBarSurface,
            alpha = PSP_XMB_BAR_GLASS_ALPHA,
            highlight = look.specularHighlight,
            isLight = look.isLight,
            highContrast = look.highContrast,
            refractionStrength = PSP_XMB_BAR_REFRACTION,
            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
            overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null,
        )
    } else {
        listOf(opaqueBarSurface)
    }

    val (activeHaloColor, activeIconForeground) = resolvePspXmbActiveHaloAndIcon(
        preferredIcon = accentForeground,
        primary = colorScheme.primary,
        primaryContainer = colorScheme.primaryContainer,
        barBackdrops = barBackdrops,
        minIconContrast = minIconContrast,
    )

    return PspXmbChromeColors(
        primaryForeground = primaryForeground,
        secondaryForeground = secondaryForeground,
        accentForeground = accentForeground,
        activeHaloColor = activeHaloColor,
        activeIconForeground = activeIconForeground,
    )
}

private fun resolvePspXmbActiveHaloAndIcon(
    preferredIcon: Color,
    primary: Color,
    primaryContainer: Color,
    barBackdrops: List<Color>,
    minIconContrast: Double,
): Pair<Color, Color> {
    val candidates = buildList {
        add(primary.copy(alpha = PSP_XMB_ACTIVE_HALO_ALPHA))
        add(primaryContainer.copy(alpha = PSP_XMB_ACTIVE_HALO_ALPHA))
        for (alpha in PSP_XMB_ACTIVE_HALO_FALLBACK_ALPHAS) {
            add(primary.copy(alpha = alpha))
        }
        add(Color.Transparent)
    }
    for (halo in candidates) {
        val compositedBackdrops = barBackdrops.map { bg ->
            if (halo.alpha <= 0f) bg else ColorContrast.compositeOver(halo, bg)
        }
        val solvedIcon = ColorContrast.ensureMinContrastAgainstAll(
            fg = preferredIcon,
            backgrounds = compositedBackdrops,
            minRatio = minIconContrast,
        )
        if (compositedBackdrops.all { bg -> ColorContrast.contrastRatio(solvedIcon, bg) >= minIconContrast }) {
            return halo to solvedIcon
        }
    }
    val fallbackIcon = ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredIcon,
        backgrounds = barBackdrops,
        minRatio = minIconContrast,
    )
    return Color.Transparent to fallbackIcon
}
