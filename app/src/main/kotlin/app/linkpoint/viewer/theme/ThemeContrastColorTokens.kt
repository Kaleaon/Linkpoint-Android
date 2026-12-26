package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Contrast-verified color tuple for recessed (secondary-focus) floating 3D HUD overlays
 * (e.g. camera/fly controls during expanded mini-chat, voice captions/chat bar during HUD
 * layout edit mode, or movement pad during active hardware input).
 *
 * Uses a lower tonal step ([ColorScheme.surfaceContainerLow]) at or above
 * [HUD_OVERLAY_SURFACE_ALPHA] (`0.95f`, or `1.0f` in Brutalist mode) paired with
 * WCAG 2.1 AA contrast-verified foreground (`>= 4.5:1`) and border (`>= 3.0:1`) tokens
 * over `#000000` and `#FFFFFF` 3D scenes instead of whole-container `Modifier.alpha` dimming.
 */
@Immutable
data class HudRecessedOverlayColors(
    val surface: Color,
    val content: Color,
    val secondaryContent: Color,
    val border: Color,
)

/** Semantic container families backed by WCAG 2.1 AA contrast-verified pairs in [ColorScheme]. */
enum class ContainerTone {
    PRIMARY,
    SECONDARY,
    TERTIARY,
    ERROR,
}

/** Opaque container/content color pair verified at >= 4.5:1 WCAG 2.1 AA contrast. */
@Immutable
data class ContrastSafeContainerColors(
    val container: Color,
    val content: Color,
)

/**
 * Contrast-verified color tokens for inline transcript search highlights.
 *
 * For inactive matches, [inactiveBackground] is normally a translucent tint derived from
 * [ColorScheme.secondary] with [inactiveForeground] set to [Color.Unspecified] so host text
 * colors (`onSurface`, `onSurfaceVariant`, or inline link color) stay intact at >= 4.5:1 WCAG 2.1 AA
 * contrast over `surface`, `surfaceContainerLow`, `surfaceContainer`, and `surfaceContainerHigh`.
 * When no visible translucent alpha meets 4.5:1, [inactiveBackground] and [inactiveForeground]
 * fall back to an opaque contrast-verified pair (`secondaryContainer` / `onSecondaryContainer`).
 */
@Immutable
data class SearchHighlightColors(
    val inactiveBackground: Color,
    val inactiveForeground: Color,
    val activeBackground: Color,
    val activeForeground: Color,
)
