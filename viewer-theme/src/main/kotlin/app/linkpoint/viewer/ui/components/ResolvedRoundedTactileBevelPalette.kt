package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color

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
        0.38f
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
