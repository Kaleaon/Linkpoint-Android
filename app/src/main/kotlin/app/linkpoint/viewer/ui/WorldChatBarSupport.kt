package app.linkpoint.viewer.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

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
    val applySurfaceTreatment: Boolean,
    val contentColor: Color?,
    val liquidGlassBorderColor: Color?,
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
    val isFrostedGlassChrome = navChrome == NavChrome.LIQUID_GLASS || navChrome == NavChrome.ORBITAL_HUD
    val isFrostedGlassBarActive = isFrostedGlassChrome && glassEnabled
    val shape = when {
        worldChatBarUsesTopPivotChrome(navChrome) -> RectangleShape
        isFrostedGlassBarActive -> CircleShape
        navChrome == NavChrome.FRUTIGER_AERO -> look.panelShape
        else -> look.inputShape
    }
    val containerColor = when {
        isFrostedGlassBarActive || navChrome == NavChrome.MAC_AQUA -> Color.Transparent

        navChrome == NavChrome.M3_EXPRESSIVE -> look.panelSurface.copy(alpha = 1f)

        (
            isFrostedGlassChrome ||
                look.surfaceTreatment == SurfaceTreatment.FROSTED ||
                look.surfaceTreatment == SurfaceTreatment.GLOSS
            ) && !glassEnabled ->
            look.panelSurface.copy(alpha = 1f)

        else -> look.panelSurface
    }
    val border = when {
        isFrostedGlassBarActive || (navChrome == NavChrome.BOTTOM_DOCK && glassEnabled) -> null

        navChrome == NavChrome.STARGATE_COMMAND -> null

        navChrome == NavChrome.FRUTIGER_AERO && glassEnabled && !inputFocused -> null

        navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused -> null

        navChrome == NavChrome.SKEUOMORPH -> look.borderStroke(
            color = if (inputFocused) look.inputFocusedBorder else look.controlBorder,
            width = look.controlBorderWidth.coerceAtLeast(1.dp),
        )

        else -> defaultBorder
    }
    val applySurfaceTreatment = !isFrostedGlassBarActive &&
        navChrome != NavChrome.SKEUOMORPH &&
        navChrome != NavChrome.MAC_AQUA
    val contentColor = if (isFrostedGlassBarActive) look.liquidGlassForeground else null
    val liquidGlassBorderColor = if (isFrostedGlassBarActive && inputFocused) {
        look.inputFocusedBorder
    } else {
        null
    }
    return WorldChatBarSurfaceConfig(
        shape = shape,
        containerColor = containerColor,
        border = border,
        applySurfaceTreatment = applySurfaceTreatment,
        contentColor = contentColor,
        liquidGlassBorderColor = liquidGlassBorderColor,
    )
}

/**
 * Returns the contrast-verified opaque fill for the nested chat channel badge inside [WorldChatBar]
 * so [ColorScheme.onSurfaceVariant] maintains >= 4.5:1 WCAG 2.1 AA contrast over worst-case scenes.
 */
internal fun resolveWorldChatChannelBadgeContainerColor(colorScheme: ColorScheme): Color = colorScheme.surfaceContainerHighest

/** Omits duplicate frosted Surface borders for active [NavChrome.LIQUID_GLASS], [NavChrome.ORBITAL_HUD], and [NavChrome.BOTTOM_DOCK]. */
internal fun worldChatBarSurfaceBorder(
    navChrome: NavChrome,
    glassEnabled: Boolean,
    border: BorderStroke,
): BorderStroke? = if (
    glassEnabled && (
        navChrome == NavChrome.LIQUID_GLASS ||
            navChrome == NavChrome.ORBITAL_HUD ||
            navChrome == NavChrome.BOTTOM_DOCK
        )
) {
    null
} else {
    border
}

internal fun resolveWorldChatBarBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    inputFocused: Boolean,
): BorderStroke? = when {
    pack.navChrome == NavChrome.WINAMP_CLASSIC || pack.navChrome == NavChrome.WIN95_CLASSIC ->
        look.borderStroke(Color.Transparent, width = 0.5.dp)

    pack.navChrome == NavChrome.M3_EXPRESSIVE && !inputFocused -> null

    else -> look.borderStroke(
        color = if (inputFocused) look.inputFocusedBorder else look.inputUnfocusedBorder,
    )
}

internal fun resolveWorldChatBarTonalElevation(
    pack: LayoutPack,
    look: ResolvedLook,
): Dp = if (
    pack.navChrome == NavChrome.BOTTOM_DOCK ||
    pack.navChrome == NavChrome.M3_EXPRESSIVE ||
    pack.navChrome == NavChrome.SKEUOMORPH
) {
    look.cardTonalElevation
} else {
    0.dp
}

internal fun resolveNearbyChatToastSpacing(
    pack: LayoutPack,
    look: ResolvedLook,
): Dp = if (pack.navChrome == NavChrome.BRUTALIST) {
    look.densityTokens.listSpacing
} else {
    6.dp
}

internal fun resolveNearbyChatToastSurfaceAlpha(
    pack: LayoutPack,
    look: ResolvedLook,
    ageFromNewest: Int,
): Float {
    val baseAlpha = when (ageFromNewest) {
        0 -> 0.88f
        1 -> 0.80f
        else -> 0.72f
    }
    return when (pack.navChrome) {
        NavChrome.BRUTALIST -> look.hudOverlaySurfaceAlpha
        NavChrome.SKEUOMORPH -> (baseAlpha + 0.08f).coerceAtMost(0.96f)
        else -> baseAlpha
    }
}

internal fun resolveNearbyChatToastBorder(
    pack: LayoutPack,
    look: ResolvedLook,
    borderAlpha: Float,
): BorderStroke? = when (pack.navChrome) {
    NavChrome.M3_EXPRESSIVE, NavChrome.STARGATE_COMMAND -> null

    NavChrome.BRUTALIST ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = look.hudOverlayBorderAlpha),
            width = look.controlBorderWidth,
        )

    NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC ->
        look.borderStroke(Color.Transparent, width = 0.5.dp)

    NavChrome.SKEUOMORPH ->
        look.borderStroke(
            color = look.controlBorder.copy(alpha = (borderAlpha + 0.25f).coerceAtMost(1f)),
            width = look.controlBorderWidth.coerceAtLeast(1.dp),
        )

    else ->
        look.borderStroke(
            color = look.inputUnfocusedBorder.copy(alpha = borderAlpha),
        )
}

/**
 * Resolves a contrast-verified Cyberpunk corner tick accent color for [WorldChatBar] and its
 * nearby chat toast pills, maintaining >= 3.0:1 WCAG 2.1 AA non-text contrast against
 * [surfaceBackground]. Uses [colorScheme.primary] when [inputFocused] and
 * [colorScheme.secondary] when unfocused.
 */
internal fun resolveWorldChatBarCyberpunkTickColor(
    colorScheme: ColorScheme,
    surfaceBackground: Color,
    inputFocused: Boolean,
): Color = ColorContrast.ensureMinContrast(
    fg = if (inputFocused) colorScheme.primary else colorScheme.secondary,
    bg = surfaceBackground.copy(alpha = 1f),
    minRatio = ColorContrast.WCAG_AA_CHROME,
)
