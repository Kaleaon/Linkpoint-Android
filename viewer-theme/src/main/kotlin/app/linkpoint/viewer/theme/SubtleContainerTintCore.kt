package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Returns a subtle translucent container tint capped at [MAX_SUBTLE_CONTAINER_TINT_ALPHA] (`0.22f`)
 * and verified via Porter-Duff SrcOver compositing over [ColorScheme.surface],
 * [ColorScheme.surfaceContainerHigh], and [ColorScheme.surfaceContainerHighest] to maintain
 * >= [ColorContrast.textFloor] contrast (4.5:1 WCAG 2.1 AA by default, 7.0:1 when [highContrast]
 * is `true`) against [ColorScheme.onSurface], [ColorScheme.onSurfaceVariant],
 * [ColorScheme.primary], and the tone-matching accent foreground ([ColorScheme.secondary],
 * [ColorScheme.tertiary], or [ColorScheme.error]).
 *
 * When [brutalist] is `true` (active [ChromeProfile.BRUTALIST] layout) and [alpha] is positive,
 * returns the opaque [opaqueContainerColors] fill (`alpha == 1.0f`) so Brutalist surfaces render
 * as flat opaque boxes instead of translucent washes.
 */
fun ColorScheme.subtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
    highContrast: Boolean = false,
    brutalist: Boolean = false,
): Color {
    val baseContainer = when (tone) {
        ContainerTone.PRIMARY -> primaryContainer
        ContainerTone.SECONDARY -> secondaryContainer
        ContainerTone.TERTIARY -> tertiaryContainer
        ContainerTone.ERROR -> errorContainer
    }.copy(alpha = 1f)
    val cappedAlpha = alpha.coerceIn(0f, MAX_SUBTLE_CONTAINER_TINT_ALPHA)
    if (cappedAlpha <= 0f) return baseContainer.copy(alpha = 0f)
    if (brutalist) return opaqueContainerColors(tone).container

    val minRatio = ColorContrast.textFloor(highContrast)
    val backdrops = listOf(surface, surfaceContainerHigh, surfaceContainerHighest)
    val foregrounds = when (tone) {
        ContainerTone.PRIMARY -> listOf(onSurface, onSurfaceVariant, primary)
        ContainerTone.SECONDARY -> listOf(onSurface, onSurfaceVariant, primary, secondary)
        ContainerTone.TERTIARY -> listOf(onSurface, onSurfaceVariant, primary, tertiary)
        ContainerTone.ERROR -> listOf(onSurface, onSurfaceVariant, primary, error)
    }
    fun meetsFloor(candidateAlpha: Float): Boolean {
        val tint = baseContainer.copy(alpha = candidateAlpha)
        for (bg in backdrops) {
            val composited = ColorContrast.compositeOver(tint, bg)
            for (fg in foregrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < minRatio) {
                    return false
                }
            }
        }
        return true
    }

    if (meetsFloor(cappedAlpha)) {
        return baseContainer.copy(alpha = cappedAlpha)
    }

    var lo = 0f
    var hi = cappedAlpha
    repeat(10) {
        val mid = (lo + hi) * 0.5f
        if (meetsFloor(mid)) lo = mid else hi = mid
    }
    return baseContainer.copy(alpha = lo)
}

/**
 * Resolves a surface/card/chip/badge fill tint that returns an opaque semantic fill
 * ([opaqueFallback] at `alpha == 1.0f`, defaulting to [ColorScheme.surfaceContainer]) whenever
 * [brutalist] (`ChromeProfile.BRUTALIST`) or [highContrast] is active, while preserving the
 * requested translucent [tint] at [alpha] in non-Brutalist standard-contrast layouts.
 */
fun ColorScheme.brutalistAwareSurfaceTint(
    tint: Color,
    alpha: Float,
    brutalist: Boolean = false,
    highContrast: Boolean = false,
    opaqueFallback: Color = surfaceContainer,
): Color {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f) return tint.copy(alpha = 0f)
    if (brutalist || highContrast) {
        val resolved = if (opaqueFallback == Color.Transparent || opaqueFallback == Color.Unspecified) {
            surfaceContainer
        } else {
            opaqueFallback
        }
        return resolved.copy(alpha = 1f)
    }
    return tint.copy(alpha = clampedAlpha)
}

/**
 * Resolves a UI border color that returns a solid opaque border (`alpha == 1.0f`) whenever
 * [brutalist] (`ChromeProfile.BRUTALIST`) or [highContrast] is active, while preserving the
 * requested translucent [color] at [alpha] in non-Brutalist standard-contrast layouts.
 */
fun ColorScheme.brutalistAwareBorderColor(
    color: Color,
    alpha: Float,
    brutalist: Boolean = false,
    highContrast: Boolean = false,
    opaqueFallback: Color = color,
): Color {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f) return color.copy(alpha = 0f)
    if (brutalist || highContrast) {
        val resolved = if (opaqueFallback == Color.Transparent || opaqueFallback == Color.Unspecified) {
            outlineVariant
        } else {
            opaqueFallback
        }
        return resolved.copy(alpha = 1f)
    }
    return color.copy(alpha = clampedAlpha)
}

/**
 * Convenience overload on [ResolvedLook] for pure-Kotlin border resolvers that have [ResolvedLook]
 * in scope without a [ColorScheme] receiver.
 */
fun ResolvedLook.brutalistAwareBorderColor(
    color: Color,
    alpha: Float,
    opaqueFallback: Color = color,
): Color {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f) return color.copy(alpha = 0f)
    if (chromeProfile == ChromeProfile.BRUTALIST || highContrast) {
        val resolved = if (opaqueFallback == Color.Transparent || opaqueFallback == Color.Unspecified) {
            controlBorder
        } else {
            opaqueFallback
        }
        return resolved.copy(alpha = 1f)
    }
    return color.copy(alpha = clampedAlpha)
}
