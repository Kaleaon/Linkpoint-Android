package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.cyberpunkChamferShape

/**
 * Container roles whose clip shape, chamfer size, and outer border suppression must stay
 * synchronized with their tactical frame decoration across layout chromes.
 */
internal enum class ChamferedContainerFrameRole {
    TOUCH_COCKPIT_ROOT,
    TOUCH_COCKPIT_HEADER,
    NON_WORLD_SPLIT_TOGGLE,
}

/**
 * Resolved clip shape, chamfer cut size, optional outer border, and chevron notch policy for a
 * container surface.
 */
internal data class ChamferedContainerFrameStyle(
    val shape: Shape,
    val chamferSize: Dp,
    val border: BorderStroke? = null,
    val showChevronNotches: Boolean = false,
)

/**
 * Single `NavChrome`-keyed source of truth for chamfered container clipping, tactical frame cut
 * size, and outer border suppression across [WorldTouchCockpit] and [NonWorldSplitHost].
 */
internal fun resolveChamferedContainerFrameStyle(
    navChrome: NavChrome,
    role: ChamferedContainerFrameRole,
    fallbackBorder: BorderStroke? = null,
): ChamferedContainerFrameStyle = when (role) {
    ChamferedContainerFrameRole.TOUCH_COCKPIT_ROOT -> when (navChrome) {
        NavChrome.STARGATE_COMMAND -> ChamferedContainerFrameStyle(
            shape = CutCornerShape(6.dp),
            chamferSize = 6.dp,
            border = null,
            showChevronNotches = false,
        )

        NavChrome.CYBERPUNK -> ChamferedContainerFrameStyle(
            shape = cyberpunkChamferShape(8.dp),
            chamferSize = 8.dp,
            border = null,
            showChevronNotches = false,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> ChamferedContainerFrameStyle(
            shape = RectangleShape,
            chamferSize = 0.dp,
            border = fallbackBorder,
            showChevronNotches = false,
        )
    }

    ChamferedContainerFrameRole.TOUCH_COCKPIT_HEADER -> when (navChrome) {
        NavChrome.CYBERPUNK -> ChamferedContainerFrameStyle(
            shape = cyberpunkChamferShape(6.dp),
            chamferSize = 6.dp,
            border = null,
        )

        NavChrome.STARGATE_COMMAND,
        NavChrome.LEFT_RAIL,
        -> ChamferedContainerFrameStyle(
            shape = RectangleShape,
            chamferSize = 0.dp,
            border = null,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> ChamferedContainerFrameStyle(
            shape = RectangleShape,
            chamferSize = 0.dp,
            border = fallbackBorder,
        )
    }

    ChamferedContainerFrameRole.NON_WORLD_SPLIT_TOGGLE -> when (navChrome) {
        NavChrome.STARGATE_COMMAND -> ChamferedContainerFrameStyle(
            shape = CutCornerShape(5.dp),
            chamferSize = 5.dp,
            border = null,
        )

        NavChrome.CYBERPUNK -> ChamferedContainerFrameStyle(
            shape = cyberpunkChamferShape(5.dp),
            chamferSize = 5.dp,
            border = null,
        )

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.LCARS_SPLIT_FRAME,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        -> ChamferedContainerFrameStyle(
            shape = RectangleShape,
            chamferSize = 0.dp,
            border = fallbackBorder,
        )
    }
}
