package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Composable convenience wrapper around [ColorScheme.subtleContainerTint] that automatically
 * propagates [LocalHighContrastEnabled] (so tinted UI surfaces clamp alpha to 7.0:1 in
 * High-Contrast mode while preserving standard 4.5:1 rendering otherwise) and
 * [LocalLinkpointLook]'s opaque-chrome policy (so Brutalist chrome renders opaque fills).
 */
@Composable
fun ColorScheme.themedSubtleContainerTint(
    tone: ContainerTone,
    alpha: Float = MAX_SUBTLE_CONTAINER_TINT_ALPHA,
): Color = subtleContainerTint(
    tone = tone,
    alpha = alpha,
    highContrast = LocalHighContrastEnabled.current,
    opaqueChrome = LocalLinkpointLook.current.chromeProfile.requiresOpaqueChrome(),
)
