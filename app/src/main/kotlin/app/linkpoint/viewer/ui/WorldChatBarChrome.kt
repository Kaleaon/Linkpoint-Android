package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.hudChipActiveCueThickness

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
    val shape = when {
        worldChatBarUsesTopPivotChrome(navChrome) -> RectangleShape
        navChrome == NavChrome.FRUTIGER_AERO -> look.panelShape
        else -> look.inputShape
    }
    val containerColor = if (navChrome == NavChrome.LIQUID_GLASS) {
        Color.Transparent
    } else {
        look.panelSurface.copy(alpha = 0.90f)
    }
    val border = when {
        navChrome == NavChrome.LIQUID_GLASS -> null
        navChrome == NavChrome.FRUTIGER_AERO && glassEnabled && !inputFocused -> null
        else -> defaultBorder
    }
    return WorldChatBarSurfaceConfig(
        shape = shape,
        containerColor = containerColor,
        border = border,
    )
}

/** Returns `true` when [WorldChatBar] should render sharp Metro (`TOP_PIVOT`) geometry and accent bar. */
internal fun worldChatBarUsesTopPivotChrome(navChrome: NavChrome): Boolean = navChrome == NavChrome.TOP_PIVOT

/** Returns the bottom accent bar height for [WorldChatBar] (`3.dp` under [NavChrome.TOP_PIVOT], `0.dp` otherwise). */
internal fun worldChatBarTopPivotAccentHeight(navChrome: NavChrome): Dp = if (navChrome == NavChrome.TOP_PIVOT) hudChipActiveCueThickness(NavChrome.TOP_PIVOT) else 0.dp

/** Draws the sharp Metro (`TOP_PIVOT`) bottom accent bar along the lower edge of [WorldChatBar]. */
internal fun Modifier.worldChatBarTopPivotAccentBar(
    barHeight: Dp,
    accentColor: Color,
): Modifier = drawWithContent {
    drawContent()
    val barPx = barHeight.toPx()
    drawRect(
        color = accentColor,
        topLeft = Offset(0f, size.height - barPx),
        size = Size(size.width, barPx),
    )
}
