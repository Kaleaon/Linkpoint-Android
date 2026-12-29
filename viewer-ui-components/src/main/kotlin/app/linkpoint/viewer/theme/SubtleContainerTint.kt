package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Composable convenience wrapper around [ColorScheme.subtleContainerTint] that automatically
 * propagates [LocalHighContrastEnabled] and [ChromeProfile.BRUTALIST] from [LocalLinkpointLook]
 * so Brutalist surfaces render opaque semantic fills while non-Brutalist surfaces clamp alpha to
 * 7.0:1 in High-Contrast mode and 4.5:1 otherwise.
 */
@Composable
fun ColorScheme.themedSubtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
): Color = subtleContainerTint(
    tone = tone,
    alpha = alpha,
    highContrast = LocalHighContrastEnabled.current,
    brutalist = LocalLinkpointLook.current.chromeProfile == ChromeProfile.BRUTALIST,
)

/**
 * Composable convenience wrapper around [ColorScheme.brutalistAwareSurfaceTint] that inspects
 * [LocalLinkpointLook] for [ChromeProfile.BRUTALIST] and [LocalHighContrastEnabled] so feature
 * cards, chips, badges, and buttons render opaque fills in Brutalist/high-contrast mode while
 * preserving translucent tints in standard packs.
 */
@Composable
fun ColorScheme.themedSurfaceTint(
    tint: Color,
    alpha: Float,
    opaqueFallback: Color = surfaceContainer,
): Color = brutalistAwareSurfaceTint(
    tint = tint,
    alpha = alpha,
    brutalist = LocalLinkpointLook.current.chromeProfile == ChromeProfile.BRUTALIST,
    highContrast = LocalHighContrastEnabled.current,
    opaqueFallback = opaqueFallback,
)

/**
 * Composable convenience wrapper around [ColorScheme.brutalistAwareBorderColor] that inspects
 * [LocalLinkpointLook] for [ChromeProfile.BRUTALIST] and [LocalHighContrastEnabled] so feature
 * borders render solid `1.0f` strokes in Brutalist/high-contrast mode while preserving translucent
 * borders in standard packs.
 */
@Composable
fun ColorScheme.themedBorderTint(
    color: Color,
    alpha: Float,
    opaqueFallback: Color = color,
): Color = brutalistAwareBorderColor(
    color = color,
    alpha = alpha,
    brutalist = LocalLinkpointLook.current.chromeProfile == ChromeProfile.BRUTALIST,
    highContrast = LocalHighContrastEnabled.current,
    opaqueFallback = opaqueFallback,
)
