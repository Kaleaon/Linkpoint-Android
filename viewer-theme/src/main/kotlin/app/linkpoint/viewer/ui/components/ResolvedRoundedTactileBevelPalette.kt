package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast

const val ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE: Float = 0.38f

data class ResolvedRoundedTactileBevelPalette(
    val topSheen: Color,
    val bottomSheen: Color,
    val topArc: Color,
    val bottomArc: Color,
)

fun resolveRoundedTactileBevelPalette(
    isLight: Boolean,
    highlight: Color,
    shadow: Color,
    raised: Boolean,
    enabled: Boolean = true,
    highContrast: Boolean = false,
): ResolvedRoundedTactileBevelPalette {
    // High contrast suppresses decorative sheen/arcs entirely
    // (tonal-suppression parity); the rim carries the edge instead.
    val alphaScale = if (highContrast) {
        0f
    } else if (enabled) {
        1f
    } else {
        ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
    }
    return if (raised) {
        ResolvedRoundedTactileBevelPalette(
            topSheen = highlight.copy(alpha = (if (isLight) 0.14f else 0.08f) * alphaScale),
            bottomSheen = shadow.copy(alpha = (if (isLight) 0.08f else 0.12f) * alphaScale),
            topArc = highlight.copy(alpha = (if (isLight) 0.42f else 0.22f) * alphaScale),
            bottomArc = shadow.copy(alpha = (if (isLight) 0.24f else 0.34f) * alphaScale),
        )
    } else {
        ResolvedRoundedTactileBevelPalette(
            topSheen = shadow.copy(alpha = (if (isLight) 0.14f else 0.22f) * alphaScale),
            bottomSheen = highlight.copy(alpha = (if (isLight) 0.08f else 0.06f) * alphaScale),
            topArc = shadow.copy(alpha = (if (isLight) 0.28f else 0.40f) * alphaScale),
            bottomArc = highlight.copy(alpha = (if (isLight) 0.24f else 0.14f) * alphaScale),
        )
    }
}

/**
 * Resolves the outer rim stroke color for [RoundedTactileBevelNode].
 *
 * Default rims (`rimColor == null`) calibrate [outlineVariant] against [surfaceContainerHigh]
 * using [ColorContrast.chromeFloor] (`4.5:1` in High-Contrast mode, `3.0:1` otherwise).
 * Disabled rims (`enabled == false`) scale their resolved alpha by
 * [ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE] (`0.38f`) to match [resolveRoundedTactileBevelPalette].
 */
fun resolveRoundedTactileBevelRimColor(
    rimColor: Color?,
    outlineVariant: Color,
    surfaceContainerHigh: Color,
    enabled: Boolean = true,
    highContrast: Boolean = false,
): Color {
    val resolved = rimColor ?: ColorContrast.ensureMinContrast(
        fg = outlineVariant,
        bg = surfaceContainerHigh,
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
    return if (enabled) {
        resolved
    } else {
        resolved.copy(alpha = resolved.alpha * ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE)
    }
}
