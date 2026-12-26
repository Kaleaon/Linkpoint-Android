package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val WINAMP_RAIL_PLAYLIST_HEADER_HEIGHT: Dp = 20.dp

/**
 * Fixed vertical chrome budget passed from [WinampClassicShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the `PLAYLIST` header label and, when compact landscape
 * mode merges the top bar into the rail, the 48dp [ShellCompactRailHeaderSection], horizontal
 * divider, and two extra `Column` gaps.
 */
@Immutable
internal data class WinampRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveWinampRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): WinampRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = WINAMP_RAIL_PLAYLIST_HEADER_HEIGHT + SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
        WinampRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider + safeGap * 2,
        )
    } else {
        WinampRailChromeBudget(
            baseHeaderHeight = WINAMP_RAIL_PLAYLIST_HEADER_HEIGHT,
            minHeaderHeight = WINAMP_RAIL_PLAYLIST_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}
