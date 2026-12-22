package app.linkpoint.viewer.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Pure visibility gate for the auto-fading nearby chat overlay strip.
 * Hides immediately when the mini-feed is open, a command error banner is visible, or no toasts remain.
 */
internal fun shouldShowNearbyChatOverlay(
    showFeed: Boolean,
    commandError: String?,
    activeToasts: List<NearbyChatToastItem>,
): Boolean = !showFeed && commandError == null && activeToasts.isNotEmpty()

internal fun resolveNearbyChatOverlayEnterTransition(reducedMotion: Boolean): EnterTransition = if (reducedMotion) EnterTransition.None else fadeIn() + expandVertically(expandFrom = Alignment.Bottom)

internal fun resolveNearbyChatOverlayExitTransition(reducedMotion: Boolean): ExitTransition = if (reducedMotion) ExitTransition.None else fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)

internal data class WorldChatBarSurfaceConfig(
    val shape: Shape,
    val containerColor: Color,
    val border: BorderStroke?,
)

internal fun resolveWorldChatBarSurfaceConfig(
    navChrome: NavChrome,
    look: ResolvedLook,
    inputFocused: Boolean,
    glassEnabled: Boolean,
): WorldChatBarSurfaceConfig {
    val defaultBorder = if (
        navChrome == NavChrome.WINAMP_CLASSIC || navChrome == NavChrome.WIN95_CLASSIC
    ) {
        look.borderStroke(Color.Transparent, width = 0.5.dp)
    } else {
        look.borderStroke(
            color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
        )
    }
    val shape = if (navChrome == NavChrome.FRUTIGER_AERO) look.panelShape else look.inputShape
    val isLiquidGlassActive = navChrome == NavChrome.LIQUID_GLASS && glassEnabled
    val containerColor = if (isLiquidGlassActive) {
        Color.Transparent
    } else {
        look.panelSurface.copy(alpha = 0.90f)
    }
    val border = when {
        isLiquidGlassActive || (navChrome == NavChrome.BOTTOM_DOCK && glassEnabled) -> null
        navChrome == NavChrome.FRUTIGER_AERO && glassEnabled && !inputFocused -> null
        else -> defaultBorder
    }
    return WorldChatBarSurfaceConfig(
        shape = shape,
        containerColor = containerColor,
        border = border,
    )
}

/** Omits duplicate frosted Surface borders for [NavChrome.LIQUID_GLASS] and active [NavChrome.BOTTOM_DOCK]. */
internal fun worldChatBarSurfaceBorder(
    navChrome: NavChrome,
    glassEnabled: Boolean,
    border: BorderStroke,
): BorderStroke? = if (navChrome == NavChrome.LIQUID_GLASS || (navChrome == NavChrome.BOTTOM_DOCK && glassEnabled)) null else border
