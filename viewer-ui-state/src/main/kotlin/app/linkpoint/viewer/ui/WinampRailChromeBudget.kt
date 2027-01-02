package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val WINAMP_RAIL_PLAYLIST_HEADER_VERTICAL_PADDING: Dp = 4.dp
private val WINAMP_RAIL_PLAYLIST_HEADER_TEXT_HEIGHT: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT

/**
 * Fixed vertical chrome budget passed from [WinampClassicShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the font-scaled `PLAYLIST` header label (with 2.dp top and
 * bottom vertical padding) and, when compact landscape mode merges the top bar into the rail, the
 * 48dp [ShellCompactRailHeaderSection], horizontal divider, and two extra `Column` gaps.
 */
@Immutable
data class WinampRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveWinampRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    labelLineHeight: Dp = WINAMP_RAIL_PLAYLIST_HEADER_TEXT_HEIGHT,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): WinampRailChromeBudget {
    val safeLabelLineHeight = sanitizeShellRailBudgetDp(labelLineHeight)
        .let { if (it > 0.dp) it else WINAMP_RAIL_PLAYLIST_HEADER_TEXT_HEIGHT }
    val shared = resolveShellRailChromeBudget(
        baseGap = baseGap,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        dividerThickness = dividerThickness,
        customMinHeaderHeight = WINAMP_RAIL_PLAYLIST_HEADER_VERTICAL_PADDING,
        customMinHeaderFontScaledHeight = safeLabelLineHeight,
        fontScale = fontScale,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )
    return WinampRailChromeBudget(
        baseHeaderHeight = shared.baseHeaderHeight,
        minHeaderHeight = shared.minHeaderHeight,
        extraFixedHeight = shared.extraFixedHeight,
    )
}
