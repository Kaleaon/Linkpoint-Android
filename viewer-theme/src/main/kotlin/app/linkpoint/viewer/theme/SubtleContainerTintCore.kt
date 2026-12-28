package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Returns a subtle container tint capped at [MAX_SUBTLE_CONTAINER_TINT_ALPHA] (`0.22f`)
 * and verified via Porter-Duff SrcOver compositing over both [ColorScheme.surface] and
 * [ColorScheme.surfaceContainerHigh] to maintain >= [ColorContrast.textFloor] contrast
 * (4.5:1 WCAG 2.1 AA by default, 7.0:1 when [highContrast] is `true`) against
 * [ColorScheme.onSurface], [ColorScheme.onSurfaceVariant], [ColorScheme.primary], and the
 * tone-matching accent foreground ([ColorScheme.secondary], [ColorScheme.tertiary], or
 * [ColorScheme.error]).
 *
 * When [opaqueChrome] is `true` (e.g. [ChromeProfile.BRUTALIST]), composites the contrast-safe
 * tint over opaque [ColorScheme.surface] via [ColorContrast.compositeOver] so the returned color
 * has `alpha == 1.0f` while preserving WCAG contrast floors.
 */
fun ColorScheme.subtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
    highContrast: Boolean = false,
    opaqueChrome: Boolean = false,
): Color {
    val baseContainer = when (tone) {
        ContainerTone.PRIMARY -> primaryContainer
        ContainerTone.SECONDARY -> secondaryContainer
        ContainerTone.TERTIARY -> tertiaryContainer
        ContainerTone.ERROR -> errorContainer
    }.copy(alpha = 1f)
    val cappedAlpha = alpha.coerceIn(0f, MAX_SUBTLE_CONTAINER_TINT_ALPHA)
    if (cappedAlpha <= 0f) {
        return if (opaqueChrome) surface.copy(alpha = 1f) else baseContainer.copy(alpha = 0f)
    }

    val minRatio = ColorContrast.textFloor(highContrast)
    val backdrops = listOf(surface, surfaceContainerHigh)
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

    val resolvedAlpha = if (meetsFloor(cappedAlpha)) {
        cappedAlpha
    } else {
        var lo = 0f
        var hi = cappedAlpha
        repeat(10) {
            val mid = (lo + hi) * 0.5f
            if (meetsFloor(mid)) lo = mid else hi = mid
        }
        lo
    }
    val resolvedTint = baseContainer.copy(alpha = resolvedAlpha)
    return if (opaqueChrome) {
        ColorContrast.compositeOver(resolvedTint, surface.copy(alpha = 1f))
    } else {
        resolvedTint
    }
}
