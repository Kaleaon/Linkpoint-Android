package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.ui.components.LocalThemedContainerBackgroundColor

/**
 * Composable convenience wrapper around [ColorScheme.subtleContainerTint] that automatically
 * propagates [LocalHighContrastEnabled] and [ResolvedLook.usesWireframeChromePolicy] from
 * [LocalLinkpointLook] so wireframe chrome surfaces ([ChromeProfile.BRUTALIST] and
 * [ChromeProfile.TERMINAL_CRT]) render opaque semantic fills while non-wireframe surfaces clamp
 * alpha to 7.0:1 in High-Contrast mode and 4.5:1 otherwise.
 */
@Composable
fun ColorScheme.themedSubtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
): Color = subtleContainerTint(
    tone = tone,
    alpha = alpha,
    highContrast = LocalHighContrastEnabled.current,
    brutalist = LocalLinkpointLook.current.usesWireframeChromePolicy,
)

/**
 * Composable convenience wrapper around [ColorScheme.brutalistAwareSurfaceTint] that inspects
 * [LocalLinkpointLook] for [ResolvedLook.usesWireframeChromePolicy], [LocalHighContrastEnabled],
 * and [LocalThemedContainerBackgroundColor] so feature cards, chips, badges, and header actions
 * render contrast-safe opaque fills under wireframe chrome policy or high-contrast mode and
 * contrast-clamped translucent tints in standard packs.
 */
@Composable
fun ColorScheme.themedSurfaceTint(
    tint: Color,
    alpha: Float,
    opaqueFallback: Color = Color.Unspecified,
    foreground: Color = tint,
    backdrops: List<Color>? = null,
    minContrastRatio: Double? = null,
): Color {
    val hostBackdrop = LocalThemedContainerBackgroundColor.current?.takeIf {
        it != Color.Transparent && it != Color.Unspecified && it.alpha > 0f
    }?.copy(alpha = 1f)
    val resolvedFallback = if (opaqueFallback == Color.Unspecified || opaqueFallback == Color.Transparent) {
        hostBackdrop ?: surfaceContainer
    } else {
        opaqueFallback
    }
    val resolvedBackdrops = backdrops ?: if (hostBackdrop != null) {
        listOf(hostBackdrop)
    } else {
        listOf(surface, surfaceContainerHigh, surfaceContainerHighest)
    }
    return brutalistAwareSurfaceTint(
        tint = tint,
        alpha = alpha,
        brutalist = LocalLinkpointLook.current.usesWireframeChromePolicy,
        highContrast = LocalHighContrastEnabled.current,
        opaqueFallback = resolvedFallback,
        foreground = foreground,
        backdrops = resolvedBackdrops,
        minContrastRatio = minContrastRatio,
    )
}

/**
 * Composable convenience wrapper around [ColorScheme.brutalistAwareBorderColor] that inspects
 * [LocalLinkpointLook] for [ResolvedLook.usesWireframeChromePolicy] and [LocalHighContrastEnabled]
 * so feature borders render solid `1.0f` strokes under wireframe chrome policy or high-contrast
 * mode while preserving translucent borders in standard packs.
 */
@Composable
fun ColorScheme.themedBorderTint(
    color: Color,
    alpha: Float,
    opaqueFallback: Color = color,
): Color = brutalistAwareBorderColor(
    color = color,
    alpha = alpha,
    brutalist = LocalLinkpointLook.current.usesWireframeChromePolicy,
    highContrast = LocalHighContrastEnabled.current,
    opaqueFallback = opaqueFallback,
)
