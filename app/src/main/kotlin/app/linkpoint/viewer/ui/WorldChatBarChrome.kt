package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.hudChipActiveCueThickness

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
