package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ResolvedLook

/**
 * Resolves the `borderOverride` for `world_autopilot_strip` from [look] and [colorScheme].
 * Omits the override under borderless [CardStyle.TONAL] packs (`M3_EXPRESSIVE`, where
 * [ResolvedLook.cardBorder] is `null`) so [ThemedHudSurface] renders borderless, while
 * preserving the WCAG AA contrast-guarded [resolveAutopilotStripBorderColor] stroke for
 * non-tonal packs.
 */
fun resolveAutopilotStripBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke? = if (look.look.card == CardStyle.TONAL && look.cardBorder == null) {
    null
} else {
    look.borderStroke(color = resolveAutopilotStripBorderColor(colorScheme, chromeFloor = look.chromeFloor))
}

fun resolveAutopilotStripBorderColor(
    colorScheme: ColorScheme,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    fg = colorScheme.tertiary,
    bg = colorScheme.tertiaryContainer.copy(alpha = 1f),
    minRatio = chromeFloor,
)
