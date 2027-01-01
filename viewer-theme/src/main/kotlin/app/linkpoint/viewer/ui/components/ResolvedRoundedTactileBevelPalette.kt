package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.GeneratedCanonicalDensityAndBevelTokens

const val ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE: Float =
    GeneratedCanonicalDensityAndBevelTokens.TactileBevel.DISABLED_ALPHA_SCALE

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
    val bevel = GeneratedCanonicalDensityAndBevelTokens.TactileBevel
    // High contrast suppresses decorative sheen/arcs entirely
    // (tonal-suppression parity); the rim carries the edge instead.
    val alphaScale = if (highContrast) {
        bevel.HIGH_CONTRAST_ALPHA_SCALE
    } else if (enabled) {
        1f
    } else {
        ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
    }
    return if (raised) {
        ResolvedRoundedTactileBevelPalette(
            topSheen = highlight.copy(
                alpha = (if (isLight) bevel.RAISED_LIGHT_TOP_SHEEN else bevel.RAISED_DARK_TOP_SHEEN) * alphaScale,
            ),
            bottomSheen = shadow.copy(
                alpha = (if (isLight) bevel.RAISED_LIGHT_BOTTOM_SHEEN else bevel.RAISED_DARK_BOTTOM_SHEEN) * alphaScale,
            ),
            topArc = highlight.copy(
                alpha = (if (isLight) bevel.RAISED_LIGHT_TOP_ARC else bevel.RAISED_DARK_TOP_ARC) * alphaScale,
            ),
            bottomArc = shadow.copy(
                alpha = (if (isLight) bevel.RAISED_LIGHT_BOTTOM_ARC else bevel.RAISED_DARK_BOTTOM_ARC) * alphaScale,
            ),
        )
    } else {
        ResolvedRoundedTactileBevelPalette(
            topSheen = shadow.copy(
                alpha = (if (isLight) bevel.SUNKEN_LIGHT_TOP_SHEEN else bevel.SUNKEN_DARK_TOP_SHEEN) * alphaScale,
            ),
            bottomSheen = highlight.copy(
                alpha = (if (isLight) bevel.SUNKEN_LIGHT_BOTTOM_SHEEN else bevel.SUNKEN_DARK_BOTTOM_SHEEN) * alphaScale,
            ),
            topArc = shadow.copy(
                alpha = (if (isLight) bevel.SUNKEN_LIGHT_TOP_ARC else bevel.SUNKEN_DARK_TOP_ARC) * alphaScale,
            ),
            bottomArc = highlight.copy(
                alpha = (if (isLight) bevel.SUNKEN_LIGHT_BOTTOM_ARC else bevel.SUNKEN_DARK_BOTTOM_ARC) * alphaScale,
            ),
        )
    }
}

/**
 * Resolves the outer rim stroke color for [RoundedTactileBevelNode].
 *
 * Both default (`rimColor == null`, falling back to [outlineVariant]) and custom [rimColor]
 * inputs are calibrated against [surfaceContainerHigh] using [ColorContrast.chromeFloor]
 * (`4.5:1` in High-Contrast mode, `3.0:1` otherwise). Disabled rims (`enabled == false`) scale
 * their resolved alpha by [ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA] (`0.65f`) in
 * High-Contrast mode so control boundaries stay legible when decorative bevel arcs are hidden,
 * and by [ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE] (`0.38f`) in standard mode to match
 * [resolveRoundedTactileBevelPalette].
 */
fun resolveRoundedTactileBevelRimColor(
    rimColor: Color?,
    outlineVariant: Color,
    surfaceContainerHigh: Color,
    enabled: Boolean = true,
    highContrast: Boolean = false,
): Color {
    val resolved = ColorContrast.ensureMinContrast(
        fg = rimColor ?: outlineVariant,
        bg = surfaceContainerHigh,
        minRatio = ColorContrast.chromeFloor(highContrast),
    )
    if (enabled) return resolved
    val disabledAlphaScale = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE
    }
    return resolved.copy(alpha = resolved.alpha * disabledAlphaScale)
}
