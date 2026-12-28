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
internal data class FrutigerAeroShellContrastColors(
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
internal fun resolveFrutigerAeroShellContrastColors(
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

@Immutable
internal data class PspXmbChromeColors(
    val primaryForeground: Color,
    val secondaryForeground: Color,
    val accentForeground: Color,
)

internal fun resolvePspXmbChromeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
): PspXmbChromeColors = if (glassEnabled) {
    PspXmbChromeColors(
        primaryForeground = look.liquidGlassForeground,
        secondaryForeground = look.liquidGlassSecondaryForeground,
        accentForeground = look.liquidGlassAccentForeground,
    )
} else {
    PspXmbChromeColors(
        primaryForeground = colorScheme.onSurface,
        secondaryForeground = colorScheme.onSurfaceVariant,
        accentForeground = colorScheme.primary,
    )
}
