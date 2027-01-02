package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import kotlin.math.floor

internal val LCARS_WORLD_MIN_RAIL_WIDTH: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
internal const val LCARS_WORLD_TOP_BAR_DEFAULT_LINE_HEIGHT_SP = 20f
internal const val LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP = 16f

/**
 * Computes the maximum World-mode LCARS start-rail width so that
 * `spineWidth + railGap + (frameHorizontalPadding * 2)` stays within the remaining
 * `15%` (`1 - LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION`) horizontal chrome budget whenever
 * the viewport can fit the rail base width.
 *
 * Floors to integer dp to avoid sub-dp pixel rounding pushing unobstructed area below `85.0%`
 * at `1.0x` density (e.g. `1024.dp * 0.15 - 8.dp = 145.6.dp -> 145.dp`), and never shrinks
 * below [minRailWidth] (`48.dp`).
 */
internal fun resolveLcarsWorldMaxRailWidth(
    lcarsViewportWidth: Dp,
    railGap: Dp = LookResolver.standardLcarsTokens().worldRailGap,
    frameHorizontalPadding: Dp = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).worldHeaderHorizontalPadding,
    defaultMaxWidth: Dp = SHELL_ADAPTIVE_RAIL_MAX_WIDTH,
    minRailWidth: Dp = LCARS_WORLD_MIN_RAIL_WIDTH,
): Dp {
    val safeMaxWidth = maxOf(minRailWidth, defaultMaxWidth)
    if (lcarsViewportWidth <= 0.dp) return safeMaxWidth
    val maxHorizontalChromeDp = lcarsViewportWidth.value * (1f - LpLayoutModel.MIN_UNOBSTRUCTED_FRACTION)
    val nonRailHorizontalChromeDp = railGap.value + (frameHorizontalPadding.value * 2f)
    val availableForRailDp = floor(maxHorizontalChromeDp - nonRailHorizontalChromeDp).dp
    return availableForRailDp.coerceIn(minRailWidth, safeMaxWidth)
}

/**
 * Estimates World-mode LCARS top bar height for [resolveLcarsWorldChromePolicy] using the active
 * [effectiveFontScale], [titleSmallLineHeightSp], and [topBarVerticalPadding], preserving the base
 * `toolbarHeight + (panelGap / 2)` (`50.dp` non-compact / `48.dp` compact) at `1.0x` font scale.
 */
internal fun resolveLcarsWorldTopBarHeight(
    toolbarHeight: Dp,
    panelGap: Dp,
    isCompactHeight: Boolean,
    effectiveFontScale: Float = 1f,
    titleSmallLineHeightSp: Float = LCARS_WORLD_TOP_BAR_DEFAULT_LINE_HEIGHT_SP,
    topBarVerticalPadding: Dp = LookResolver.standardLcarsTokens().worldTopBarVerticalPadding,
): Dp {
    val safeFontScale = effectiveFontScale.coerceAtLeast(1f)
    val safeTitleLineHeight = titleSmallLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_WORLD_TOP_BAR_DEFAULT_LINE_HEIGHT_SP
    val safeTopBarVerticalPadding = topBarVerticalPadding
        .takeIf { it.value.isFinite() }
        ?.coerceAtLeast(0.dp)
        ?: 0.dp
    val scaledContentHeight = (safeTitleLineHeight * safeFontScale).dp + safeTopBarVerticalPadding
    val barHeight = maxOf(toolbarHeight, scaledContentHeight)
    val gapAfterTopBar = if (isCompactHeight) 0.dp else panelGap / 2
    return barHeight + gapAfterTopBar
}

/**
 * Estimates World-mode LCARS compact bottom bar height for [resolveLcarsWorldChromePolicy] using
 * the active [effectiveFontScale], [labelSmallLineHeightSp], [tabIconSize] (`18.dp` at standard
 * density), [activeIndicatorHeight] (`3.dp`), and vertical padding, preserving `52.dp` at
 * `1.0x`–`1.3x` font scale while scaling accurately at `1.5x` (`53.dp`), `1.75x` (`57.dp`), and
 * `2.0x` (`61.dp`).
 */
internal fun resolveLcarsWorldBottomBarHeight(
    dockBarHeight: Dp,
    tabVerticalPadding: Dp = LookResolver.densityTokensFor(LayoutPacks.LCARS).microSpacing,
    effectiveFontScale: Float = 1f,
    labelSmallLineHeightSp: Float = LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP,
    activeIndicatorHeight: Dp = LookResolver.standardLcarsTokens().activeTabIndicatorHeight,
    barVerticalPadding: Dp = LookResolver.standardLcarsTokens().worldBottomBarVerticalPadding,
    tabIconSize: Dp = LookResolver.standardLcarsTokens().compactNavTabIconSize,
): Dp {
    val safeFontScale = effectiveFontScale.coerceAtLeast(1f)
    val safeLabelLineHeight = labelSmallLineHeightSp.takeIf { it.isFinite() && it > 0f }
        ?: LCARS_WORLD_BOTTOM_BAR_DEFAULT_LINE_HEIGHT_SP
    val safeIndicatorHeight = activeIndicatorHeight.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeTabIconSize = tabIconSize.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val scaledTabContentHeight =
        safeTabIconSize +
            safeIndicatorHeight +
            (safeLabelLineHeight * safeFontScale).dp +
            (tabVerticalPadding * 2)
    val tabHeight = maxOf(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, scaledTabContentHeight)
    return maxOf(
        dockBarHeight,
        tabHeight + (barVerticalPadding * 2),
    )
}
