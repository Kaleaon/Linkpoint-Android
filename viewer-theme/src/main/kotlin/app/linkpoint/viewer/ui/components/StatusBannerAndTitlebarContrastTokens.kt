package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.linkpoint.viewer.theme.ColorContrast

/**
 * Opaque, WCAG-contrast-verified colors for inline warning/error alerts nested inside a
 * colored status banner (such as `InventoryUnpackStatusBanner` over `primaryContainer`).
 */
@Immutable
data class InventoryUnpackInlineAlertColors(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
)

/**
 * Resolves opaque, contrast-verified inline alert colors for nested warning/error rows inside
 * `InventoryUnpackStatusBanner`, guaranteeing `>= 4.5:1` (`>= 7.0:1` in High Contrast) text
 * contrast on opaque `errorContainer` and `>= 3.0:1` (`>= 4.5:1` in High Contrast) border
 * contrast against [parentContainer].
 */
fun resolveInventoryUnpackInlineAlertColors(
    colorScheme: ColorScheme,
    parentContainer: Color,
    highContrast: Boolean,
): InventoryUnpackInlineAlertColors {
    val containerColor = colorScheme.errorContainer.copy(alpha = 1f)
    val contentColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.onErrorContainer.copy(alpha = 1f),
        bg = containerColor,
        minRatio = ColorContrast.textFloor(highContrast),
    )
    val borderColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.error.copy(alpha = 1f),
        bg = parentContainer.copy(alpha = 1f),
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
    return InventoryUnpackInlineAlertColors(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
    )
}

/**
 * Opaque, WCAG-contrast-verified horizontal gradient stops and foreground color for Classic
 * Win95 titlebars (`Win95ClassicShell`).
 */
@Immutable
data class Win95TitlebarGradientColors(
    val start: Color,
    val end: Color,
    val content: Color,
)

/**
 * Resolves opaque, contrast-verified horizontal titlebar gradient stops and foreground text color
 * for Classic Win95 titlebars (shells, floaters, tool panels, and dialogs) so active and inactive
 * titlebars preserve their classic subtle gradient while guaranteeing WCAG AA (`>= 4.5:1`) or
 * High-Contrast (`>= 7.0:1`) legibility across every horizontal position.
 */
fun resolveWin95TitlebarGradientColors(
    colorScheme: ColorScheme,
    highContrast: Boolean,
    startColor: Color = colorScheme.primary,
    preferredContent: Color = colorScheme.onPrimary,
): Win95TitlebarGradientColors {
    val textFloor = ColorContrast.textFloor(highContrast)
    val start = startColor.copy(alpha = 1f)
    val content = ColorContrast.ensureMinContrast(
        fg = preferredContent.copy(alpha = 1f),
        bg = start,
        minRatio = textFloor,
    )
    val gradientSamples = listOf(0.25f, 0.5f, 0.75f, 1.0f)
    val preferredEnd = ColorContrast.compositeOver(
        foreground = start.copy(alpha = 0.85f),
        background = colorScheme.surface.copy(alpha = 1f),
    )
    val clampedEnd = if (gradientSamples.all { t -> ColorContrast.contrastRatio(content, lerp(start, preferredEnd, t)) >= textFloor }) {
        preferredEnd
    } else {
        val candidate = ColorContrast.ensureMinContrast(
            fg = preferredEnd,
            bg = content,
            minRatio = textFloor,
        )
        if (gradientSamples.all { t -> ColorContrast.contrastRatio(content, lerp(start, candidate, t)) >= textFloor }) {
            candidate
        } else {
            start
        }
    }
    return Win95TitlebarGradientColors(
        start = start,
        end = clampedEnd,
        content = content,
    )
}
