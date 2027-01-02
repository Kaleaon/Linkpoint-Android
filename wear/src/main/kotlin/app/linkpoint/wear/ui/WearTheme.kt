package app.linkpoint.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.protolayout.types.LayoutColor
import app.linkpoint.core.wear.WearColorVisionMode
import androidx.wear.compose.material3.ColorScheme as WearComposeColorScheme
import androidx.wear.protolayout.material3.ColorScheme as WearProtoLayoutColorScheme

/**
 * Provides the active OLED-safe, contrast-verified [WearResolvedPalette] to `:wear` composables.
 */
val LocalWearStatusColors = staticCompositionLocalOf { WearStatusPalette.DEFAULT }

/**
 * Builds a Wear Compose Material 3 [WearComposeColorScheme] from a resolved canonical Wear palette.
 */
fun wearComposeColorScheme(palette: WearResolvedPalette): WearComposeColorScheme = WearComposeColorScheme(
    primary = palette.primary,
    primaryDim = palette.primaryContainer,
    primaryContainer = palette.primaryContainer,
    onPrimary = palette.onPrimary,
    onPrimaryContainer = palette.onPrimaryContainer,
    secondary = palette.secondary,
    secondaryDim = palette.chipSurface,
    secondaryContainer = palette.chipSurface,
    onSecondary = palette.onSecondary,
    onSecondaryContainer = palette.textPrimary,
    tertiary = palette.away,
    tertiaryDim = palette.chipDisabled,
    tertiaryContainer = palette.chipSurface,
    onTertiary = palette.onAway,
    onTertiaryContainer = palette.textPrimary,
    surfaceContainerLow = palette.cardSurface,
    surfaceContainer = palette.chipSurface,
    surfaceContainerHigh = palette.chipSurface,
    onSurface = palette.textPrimary,
    onSurfaceVariant = palette.textSecondary,
    outline = palette.outline,
    outlineVariant = palette.outline,
    background = palette.tileBackground,
    onBackground = palette.textPrimary,
    error = palette.error,
    errorDim = palette.danger,
    errorContainer = palette.danger,
    onError = palette.onDanger,
    onErrorContainer = palette.onDanger,
)

/**
 * Builds a Wear ProtoLayout Material 3 [WearProtoLayoutColorScheme] from a resolved canonical Wear palette.
 */
fun wearProtoLayoutColorScheme(palette: WearResolvedPalette): WearProtoLayoutColorScheme = WearProtoLayoutColorScheme(
    primary = LayoutColor(palette.primaryArgb),
    primaryDim = LayoutColor(palette.primaryContainerArgb),
    primaryContainer = LayoutColor(palette.primaryContainerArgb),
    onPrimary = LayoutColor(palette.onPrimaryArgb),
    onPrimaryContainer = LayoutColor(palette.onPrimaryContainerArgb),
    secondary = LayoutColor(palette.secondaryArgb),
    secondaryDim = LayoutColor(palette.chipSurfaceArgb),
    secondaryContainer = LayoutColor(palette.chipSurfaceArgb),
    onSecondary = LayoutColor(palette.onSecondaryArgb),
    onSecondaryContainer = LayoutColor(palette.textPrimaryArgb),
    tertiary = LayoutColor(palette.awayArgb),
    tertiaryDim = LayoutColor(palette.chipDisabledArgb),
    tertiaryContainer = LayoutColor(palette.chipSurfaceArgb),
    onTertiary = LayoutColor(palette.onAwayArgb),
    onTertiaryContainer = LayoutColor(palette.textPrimaryArgb),
    surfaceContainerLow = LayoutColor(palette.cardSurfaceArgb),
    surfaceContainer = LayoutColor(palette.chipSurfaceArgb),
    surfaceContainerHigh = LayoutColor(palette.chipSurfaceArgb),
    onSurface = LayoutColor(palette.textPrimaryArgb),
    onSurfaceVariant = LayoutColor(palette.textSecondaryArgb),
    outline = LayoutColor(palette.outlineArgb),
    outlineVariant = LayoutColor(palette.outlineArgb),
    background = LayoutColor(palette.tileBackgroundArgb),
    onBackground = LayoutColor(palette.textPrimaryArgb),
    error = LayoutColor(palette.errorArgb),
    errorDim = LayoutColor(palette.dangerArgb),
    errorContainer = LayoutColor(palette.dangerArgb),
    onError = LayoutColor(palette.onDangerArgb),
    onErrorContainer = LayoutColor(palette.onDangerArgb),
)

/**
 * Wear OS Material 3 theme backed by the phone's synced Linkpoint palette key.
 *
 * Always renders an OLED-safe dark surface hierarchy and supplies WCAG 2.1 AA contrast-verified
 * semantic colors via [LocalWearStatusColors].
 */
@Composable
fun LinkpointWearTheme(
    paletteKey: String = GeneratedWearDesignTokens.DEFAULT_PALETTE_KEY,
    highContrast: Boolean = false,
    colorVisionMode: WearColorVisionMode = WearColorVisionMode.OFF,
    content: @Composable () -> Unit,
) {
    val resolvedPalette = remember(paletteKey, highContrast, colorVisionMode) {
        WearStatusPalette.resolve(
            paletteKey = paletteKey,
            highContrast = highContrast,
            colorVisionMode = colorVisionMode,
        )
    }
    val colorScheme = remember(resolvedPalette) { wearComposeColorScheme(resolvedPalette) }
    CompositionLocalProvider(LocalWearStatusColors provides resolvedPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content,
        )
    }
}
