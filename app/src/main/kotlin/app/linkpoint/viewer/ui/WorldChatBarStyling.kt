package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook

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
    pack.navChrome == NavChrome.ORBITAL_HUD ||
    pack.navChrome == NavChrome.M3_EXPRESSIVE
) {
    look.cardElevation
} else {
    0.dp
}
