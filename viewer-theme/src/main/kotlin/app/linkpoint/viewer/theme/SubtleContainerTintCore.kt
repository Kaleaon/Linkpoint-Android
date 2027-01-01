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
 * Resolves a surface/card/chip/badge fill tint with WCAG contrast guards across standard,
 * Brutalist (`ChromeProfile.BRUTALIST`), and high-contrast modes.
 *
 * - When [brutalist] or [highContrast] is active, returns an opaque fill (`alpha == 1.0f`)
 *   preferring [opaqueFallback] (defaulting to [ColorScheme.surfaceContainer]). When
 *   [opaqueFallback] fails [minContrastRatio] (defaulting to [ColorContrast.textFloor]) against
 *   [foreground], selects a contrast-safe opaque fallback from [backdrops], the semantic paired
 *   container (such as [ColorScheme.primary] when [tint] is [ColorScheme.onPrimary]), or the
 *   highest-contrast surface token.
 * - In standard non-Brutalist mode, runs a 10-step Porter-Duff SrcOver alpha binary search over
 *   [backdrops] (defaulting to [ColorScheme.surface], [ColorScheme.surfaceContainerHigh], and
 *   [ColorScheme.surfaceContainerHighest]) so `tint.copy(alpha = resolvedAlpha)` keeps [foreground]
 *   and [ColorScheme.onSurface] at or above [minContrastRatio] (defaulting to
 *   [ColorContrast.textFloor]).
 */
fun ColorScheme.brutalistAwareSurfaceTint(
    tint: Color,
    alpha: Float,
    brutalist: Boolean = false,
    highContrast: Boolean = false,
    opaqueFallback: Color = surfaceContainer,
    foreground: Color = tint,
    backdrops: List<Color> = listOf(surface, surfaceContainerHigh, surfaceContainerHighest),
    minContrastRatio: Double? = null,
): Color {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f) return tint.copy(alpha = 0f)

    val minRatio = minContrastRatio ?: ColorContrast.textFloor(highContrast)
    val effectiveBackdrops = backdrops
        .filter { it != Color.Transparent && it != Color.Unspecified }
        .map { it.copy(alpha = 1f) }
        .ifEmpty { listOf(surface, surfaceContainerHigh, surfaceContainerHighest).map { it.copy(alpha = 1f) } }
    val opaqueTint = tint.copy(alpha = 1f)
    val opaqueForeground = foreground
        .takeIf { it != Color.Transparent && it != Color.Unspecified }
        ?.copy(alpha = 1f)
    val isContainerOrSurfaceSelfTint = foreground == tint &&
        !isForegroundRoleToken(opaqueTint) &&
        isContainerOrSurfaceTintToken(opaqueTint)

    if (brutalist || highContrast) {
        val usesDefaultFallback = opaqueFallback == Color.Transparent ||
            opaqueFallback == Color.Unspecified ||
            opaqueFallback == surfaceContainer
        val requestedFallback = if (opaqueFallback == Color.Transparent || opaqueFallback == Color.Unspecified) {
            surfaceContainer
        } else {
            opaqueFallback
        }.copy(alpha = 1f)
        if (!usesDefaultFallback || opaqueForeground == null || isContainerOrSurfaceSelfTint) {
            return requestedFallback
        }
        if (ColorContrast.contrastRatio(opaqueForeground, requestedFallback) >= minRatio) {
            return requestedFallback
        }
        return selectContrastSafeOpaqueFallback(
            tint = opaqueTint,
            foreground = opaqueForeground,
            hostBackdrops = effectiveBackdrops,
            minRatio = minRatio,
        )
    }

    val opaqueOnSurface = onSurface.copy(alpha = 1f)
    val checkedForegrounds = buildList {
        if (opaqueForeground != null && !isContainerOrSurfaceSelfTint) {
            add(opaqueForeground)
        }
        if (effectiveBackdrops.all { ColorContrast.contrastRatio(opaqueOnSurface, it) >= minRatio }) {
            if (opaqueOnSurface !in this) {
                add(opaqueOnSurface)
            }
        }
    }
    if (checkedForegrounds.isEmpty()) {
        return tint.copy(alpha = clampedAlpha)
    }

    fun meetsFloor(candidateAlpha: Float): Boolean {
        val candidateTint = opaqueTint.copy(alpha = candidateAlpha)
        for (bg in effectiveBackdrops) {
            val composited = ColorContrast.compositeOver(candidateTint, bg)
            for (fg in checkedForegrounds) {
                if (ColorContrast.contrastRatio(fg, composited) < minRatio) {
                    return false
                }
            }
        }
        return true
    }

    if (meetsFloor(clampedAlpha)) {
        return tint.copy(alpha = clampedAlpha)
    }

    var lo = 0f
    var hi = clampedAlpha
    repeat(10) {
        val mid = (lo + hi) * 0.5f
        if (meetsFloor(mid)) lo = mid else hi = mid
    }
    return tint.copy(alpha = lo)
}

private fun ColorScheme.isForegroundRoleToken(opaqueColor: Color): Boolean = opaqueColor == primary.copy(alpha = 1f) ||
    opaqueColor == secondary.copy(alpha = 1f) ||
    opaqueColor == tertiary.copy(alpha = 1f) ||
    opaqueColor == error.copy(alpha = 1f) ||
    opaqueColor == onPrimary.copy(alpha = 1f) ||
    opaqueColor == onSecondary.copy(alpha = 1f) ||
    opaqueColor == onTertiary.copy(alpha = 1f) ||
    opaqueColor == onError.copy(alpha = 1f) ||
    opaqueColor == onSurface.copy(alpha = 1f) ||
    opaqueColor == onSurfaceVariant.copy(alpha = 1f) ||
    opaqueColor == onPrimaryContainer.copy(alpha = 1f) ||
    opaqueColor == onSecondaryContainer.copy(alpha = 1f) ||
    opaqueColor == onTertiaryContainer.copy(alpha = 1f) ||
    opaqueColor == onErrorContainer.copy(alpha = 1f)

private fun ColorScheme.isContainerOrSurfaceTintToken(opaqueColor: Color): Boolean = opaqueColor == surface.copy(alpha = 1f) ||
    opaqueColor == surfaceVariant.copy(alpha = 1f) ||
    opaqueColor == surfaceContainer.copy(alpha = 1f) ||
    opaqueColor == surfaceContainerLow.copy(alpha = 1f) ||
    opaqueColor == surfaceContainerLowest.copy(alpha = 1f) ||
    opaqueColor == surfaceContainerHigh.copy(alpha = 1f) ||
    opaqueColor == surfaceContainerHighest.copy(alpha = 1f) ||
    opaqueColor == background.copy(alpha = 1f) ||
    opaqueColor == primaryContainer.copy(alpha = 1f) ||
    opaqueColor == secondaryContainer.copy(alpha = 1f) ||
    opaqueColor == tertiaryContainer.copy(alpha = 1f) ||
    opaqueColor == errorContainer.copy(alpha = 1f) ||
    opaqueColor == outline.copy(alpha = 1f) ||
    opaqueColor == outlineVariant.copy(alpha = 1f)

private fun ColorScheme.selectContrastSafeOpaqueFallback(
    tint: Color,
    foreground: Color,
    hostBackdrops: List<Color>,
    minRatio: Double,
): Color {
    val semanticContainer = when {
        tint == onPrimary.copy(alpha = 1f) || foreground == onPrimary.copy(alpha = 1f) -> primary
        tint == onSecondary.copy(alpha = 1f) || foreground == onSecondary.copy(alpha = 1f) -> secondary
        tint == onTertiary.copy(alpha = 1f) || foreground == onTertiary.copy(alpha = 1f) -> tertiary
        tint == onError.copy(alpha = 1f) || foreground == onError.copy(alpha = 1f) -> error
        tint == onPrimaryContainer.copy(alpha = 1f) || foreground == onPrimaryContainer.copy(alpha = 1f) -> primaryContainer
        tint == onSecondaryContainer.copy(alpha = 1f) || foreground == onSecondaryContainer.copy(alpha = 1f) -> secondaryContainer
        tint == onTertiaryContainer.copy(alpha = 1f) || foreground == onTertiaryContainer.copy(alpha = 1f) -> tertiaryContainer
        tint == onErrorContainer.copy(alpha = 1f) || foreground == onErrorContainer.copy(alpha = 1f) -> errorContainer
        else -> null
    }?.copy(alpha = 1f)

    val candidates = buildList {
        hostBackdrops.forEach { add(it) }
        if (semanticContainer != null) add(semanticContainer)
        add(surface.copy(alpha = 1f))
        add(surfaceContainerLowest.copy(alpha = 1f))
        add(surfaceContainerLow.copy(alpha = 1f))
        add(surfaceContainer.copy(alpha = 1f))
        add(surfaceContainerHigh.copy(alpha = 1f))
        add(surfaceContainerHighest.copy(alpha = 1f))
        add(background.copy(alpha = 1f))
        add(inverseSurface.copy(alpha = 1f))
    }.distinct()

    candidates.firstOrNull { ColorContrast.contrastRatio(foreground, it) >= minRatio }?.let {
        return it
    }
    return candidates.maxByOrNull { ColorContrast.contrastRatio(foreground, it) }
        ?: surfaceContainer.copy(alpha = 1f)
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
 * in scope without a [ColorScheme] receiver. Enforces solid `1.0f` borders under
 * [usesWireframeChromePolicy] or [highContrast] while preserving translucent borders in standard
 * profiles.
 */
fun ResolvedLook.brutalistAwareBorderColor(
    color: Color,
    alpha: Float,
    opaqueFallback: Color = color,
): Color {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0f) return color.copy(alpha = 0f)
    if (usesWireframeChromePolicy || highContrast) {
        val resolved = if (opaqueFallback == Color.Transparent || opaqueFallback == Color.Unspecified) {
            controlBorder
        } else {
            opaqueFallback
        }
        return resolved.copy(alpha = 1f)
    }
    return color.copy(alpha = clampedAlpha)
}
