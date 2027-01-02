package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LCARS_ELBOW_LABEL_MAX_FONT_SCALE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.math.ceil

/**
 * Parameterized rail chrome budget contract suite covering all 21 [NavChrome] shells across
 * `520.dp`–`800.dp` viewport heights (including merged headers across `520.dp`–`680.dp` compact
 * landscape heights) and `1.0x`–`1.5x` font scales.
 *
 * Verifies that every shell's resolved rail chrome budget matches its rendered headers, dividers,
 * gaps, and telemetry blocks, enforces the `48.dp` minimum primary touch target floor, and sets
 * [FitRailMetrics.requiresScroll] before silent vertical overflow can occur.
 */
@RunWith(Parameterized::class)
class All21ShellsRailChromeBudgetContractTest(
    private val chrome: NavChrome,
) {

    private data class ShellRailBudgetSpec(
        val itemCount: Int,
        val baseItemHeight: Dp,
        val baseGap: Dp,
        val verticalPadding: Dp,
        val baseHeaderHeight: Dp,
        val minHeaderHeight: Dp,
        val extraFixedHeight: Dp,
        val expectedMinChromeHeight: Dp,
        val primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
        val isVerticalStack: Boolean = false,
        val expectedBadgedTabHeight: Dp = 0.dp,
    )

    private fun resolveSpec(
        mergeHeaderIntoRail: Boolean,
        fontScale: Float,
        highContrast: Boolean = false,
        labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    ): ShellRailBudgetSpec {
        val pack = LayoutPacks.ALL.first { it.navChrome == chrome }
        val packGeometry = LpLayoutModel.geometryFor(pack.key)
        val densityTokens = LookResolver.densityTokensFor(pack)
        val spacingUnit = pack.spacingUnit
        val listSpacing = pack.look.gap
        val panelGap = packGeometry.panelGapDp.dp
        val defaultItemCount = NavDestination.ALL_ITEMS.size
        val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
        val scaledLabelHeight = ceil((labelLineHeight.value * safeFontScale).toDouble()).toFloat().dp
        val badgeHeight = maxOf(16.dp, scaledLabelHeight + 2.dp)

        fun verticalBadgedHeight(
            compressedVerticalPadding: Dp = 4.dp,
            iconHeight: Dp = 18.dp,
            minIconSlotHeight: Dp = 0.dp,
            interSlotSpacing: Dp = 0.dp,
            extraChromeHeight: Dp = 0.dp,
        ): Dp {
            val badgeTop = resolveShellTabBadgeClearance(
                fontScale = safeFontScale,
                iconSize = iconHeight,
            ).top
            val badgedIcon = maxOf(minIconSlotHeight, iconHeight + badgeTop, badgeHeight)
            return ceil(
                (compressedVerticalPadding + badgedIcon + interSlotSpacing + scaledLabelHeight + extraChromeHeight)
                    .value.toDouble(),
            ).toFloat().dp
        }

        return when (chrome) {
            NavChrome.BOTTOM_DOCK -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveCompactDockRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 64.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.BOTTOM_TERMINAL -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.dp)
                val budget = resolveTerminalRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 48.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 24.dp + divider + railBaseGap * 2
                    } else {
                        24.dp
                    },
                )
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                val railBaseGap = (listSpacing * 0.5f).coerceIn(2.dp, 4.dp)
                val baseHeader = resolveLcarsRailBaseHeaderHeight(
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    effectiveFontScale = fontScale,
                )
                val minHeader = if (mergeHeaderIntoRail) baseHeader else SHELL_FIT_RAIL_MIN_HEADER_HEIGHT
                val safeScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
                val cappedScale = safeScale.coerceAtMost(LCARS_ELBOW_LABEL_MAX_FONT_SCALE)
                val expectedBadgeHeight = maxOf(
                    LcarsChromeTokens.Default.railMergedBadgeHeight,
                    ceil(LCARS_RAIL_TWO_ROW_BASE_LINE_HEIGHT_SP * cappedScale).dp +
                        (LcarsChromeTokens.Default.railMergedBadgeVerticalPadding * 2),
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 58.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp) * 2,
                    baseHeaderHeight = baseHeader,
                    minHeaderHeight = minHeader,
                    extraFixedHeight = 0.dp,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        expectedBadgeHeight + SHELL_COMPACT_RAIL_HEADER_STACK_GAP + SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT
                    } else {
                        0.dp
                    },
                )
            }

            NavChrome.TOP_PIVOT -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 8.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 48.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.85f).coerceIn(8.dp, 12.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                )
            }

            NavChrome.LEFT_RAIL -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
                val safeLabelLineHeight = sanitizeShellRailBudgetDp(labelLineHeight)
                    .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
                val minHeader = resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    fontScale = fontScale,
                    labelLineHeight = labelLineHeight,
                )
                val baseHeader = maxOf(
                    resolveRuleAndRailBaseHeaderHeight(
                        mergeHeaderIntoRail = mergeHeaderIntoRail,
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    minHeader,
                )
                val primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                    fontScale = fontScale,
                    labelLineHeight = labelLineHeight,
                    interSlotSpacing = 2.dp,
                )
                val wordmarkMin = 8.dp + safeLabelLineHeight * 2f * fontScale.coerceAtLeast(1f)
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.5f).coerceIn(4.dp, 10.dp) * 2,
                    baseHeaderHeight = baseHeader,
                    minHeaderHeight = minHeader,
                    extraFixedHeight = 0.dp,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + wordmarkMin
                    } else {
                        wordmarkMin
                    },
                    primaryItemMinHeight = primaryItemMinHeight,
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(interSlotSpacing = 2.dp),
                )
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
                val divider = maxOf(
                    resolveShellRuleWidth(pack.borderWidth),
                    if (highContrast) 2.dp else 1.dp,
                )
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolvePressRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                    highContrast = highContrast,
                    itemCount = defaultItemCount,
                )
                val contentsRuleThickness = (divider * 1.5f).coerceAtLeast(1.5.dp)
                val expectedContentsMin = maxOf(
                    SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
                    16.dp * safeScale + contentsRuleThickness + 4.dp,
                )
                val expectedItemDividerAllowance = maxOf(
                    12.dp,
                    resolvePressRailItemDividerThickness(
                        dividerThickness = divider,
                        highContrast = highContrast,
                    ) * defaultItemCount,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 48.dp,
                    baseGap = railBaseGap,
                    verticalPadding = spacingUnit.coerceIn(8.dp, 14.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                            expectedContentsMin +
                            expectedItemDividerAllowance +
                            divider +
                            railBaseGap * 2
                    } else {
                        expectedContentsMin + expectedItemDividerAllowance
                    },
                )
            }

            NavChrome.ORBITAL_HUD -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveOrbitalRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.7f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 10.dp + divider + railBaseGap * 2
                    } else {
                        10.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.COMPACT_DOCK -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val divider = maxOf(
                    resolveShellRuleWidth(pack.borderWidth, fallback = 0.75.dp),
                    if (highContrast) 2.dp else 1.dp,
                )
                val budget = resolveCompactDockRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 66.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.PIP_BOY -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.5.dp)
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolvePipBoyRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dockTelemetryInRail = true,
                    dividerThickness = divider,
                    fontScale = safeScale,
                )
                val expectedHeader = 28.dp * safeScale +
                    if (mergeHeaderIntoRail) SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT else 0.dp
                val expectedTelemetry = 168.dp * safeScale + divider + railBaseGap * 2
                val expectedHeaderExtra = if (mergeHeaderIntoRail) {
                    divider * 2 + railBaseGap * 3
                } else {
                    divider + railBaseGap
                }
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = PIPBOY_RAIL_BASE_ITEM_HEIGHT,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = expectedHeader + expectedHeaderExtra + expectedTelemetry,
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        iconHeight = 16.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(
                        iconHeight = 16.dp,
                    ),
                )
            }

            NavChrome.STARGATE_COMMAND -> {
                val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.25.dp)
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolveStargateRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                )
                val scaledSgcLabelHeight = 20.dp * safeScale
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = if (mergeHeaderIntoRail) SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT else 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                            scaledSgcLabelHeight +
                            STARGATE_RAIL_CHEVRON_STRIP_HEIGHT +
                            divider * 2 +
                            railBaseGap * 4
                    } else {
                        scaledSgcLabelHeight + divider + railBaseGap
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        iconHeight = 15.dp,
                        extraChromeHeight = 2.5.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(
                        iconHeight = 15.dp,
                        extraChromeHeight = 2.5.dp,
                    ),
                )
            }

            NavChrome.LIQUID_GLASS -> {
                val railBaseGap = (panelGap * 0.4f).coerceIn(2.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveLiquidGlassRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 64.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.M3_EXPRESSIVE -> {
                val railBaseGap = (panelGap * 0.4f).coerceIn(0.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveM3ExpressiveRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp),
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 4.dp + divider + railBaseGap
                    } else {
                        4.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.WINAMP_CLASSIC -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 4.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.dp)
                val safeScale = fontScale.coerceAtLeast(1f)
                val safeLabelLineHeight = sanitizeShellRailBudgetDp(labelLineHeight)
                    .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
                val budget = resolveWinampRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                    labelLineHeight = labelLineHeight,
                )
                val scaledPlaylistHeader = 4.dp + safeLabelLineHeight * safeScale
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 66.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + scaledPlaylistHeader + divider + railBaseGap * 2
                    } else {
                        scaledPlaylistHeader
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        compressedVerticalPadding = 4.dp + densityTokens.microSpacing,
                        iconHeight = 16.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(
                        compressedVerticalPadding = 4.dp + densityTokens.microSpacing,
                        iconHeight = 16.dp,
                    ),
                )
            }

            NavChrome.WIN95_CLASSIC -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.dp)
                val budget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 48.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                )
            }

            NavChrome.FRUTIGER_AERO -> {
                val railItemGap = (panelGap * 0.5f).coerceIn(2.dp, 6.dp)
                val railVerticalPadding = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp)
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount - 1,
                    baseItemHeight = 58.dp,
                    baseGap = railItemGap,
                    verticalPadding = (if (mergeHeaderIntoRail) railItemGap else railVerticalPadding) + railVerticalPadding,
                    baseHeaderHeight = 48.dp,
                    minHeaderHeight = 48.dp,
                    extraFixedHeight = 0.dp,
                    expectedMinChromeHeight = 48.dp,
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.PSP_XMB -> {
                val railBaseGap = panelGap.coerceIn(6.dp, 12.dp)
                val divider = if (highContrast) {
                    resolveHighContrastShellRuleWidth(pack.borderWidth, 2.dp, fallback = 0.75.dp)
                } else {
                    resolveShellRuleWidth(pack.borderWidth, fallback = 0.75.dp)
                }
                val budget = resolveCompactDockRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 71.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 1.2f).coerceIn(10.dp, 16.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        minIconSlotHeight = 24.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(minIconSlotHeight = 24.dp),
                )
            }

            NavChrome.MAC_AQUA -> {
                val railBaseGap = (panelGap * 0.8f).coerceIn(6.dp, 10.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 70.dp,
                    baseGap = railBaseGap,
                    verticalPadding = spacingUnit.coerceIn(8.dp, 12.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        extraChromeHeight = 4.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(extraChromeHeight = 4.dp),
                )
            }

            NavChrome.SWISS_GRID -> {
                val swissSpacing = resolveSwissGridSpacing(spacingUnit = spacingUnit, panelGap = panelGap)
                val railBaseGap = swissSpacing.railItemSpacing
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolveSwissGridRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                )
                val wordmarkMin = SWISS_GRID_WORDMARK_MIN_LINE_BLOCK_HEIGHT * safeScale
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = swissSpacing.railContentVerticalPadding * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + wordmarkMin + divider + railBaseGap * 2
                    } else {
                        wordmarkMin
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.BRUTALIST -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 4.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 66.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.25f).coerceIn(0.dp, 4.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.SKEUOMORPH -> {
                val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val budget = resolveShellRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 66.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + divider + railBaseGap
                    } else {
                        0.dp
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(),
                )
            }

            NavChrome.CYBERPUNK -> {
                val railBaseGap = panelGap.coerceIn(4.dp, 8.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolveCyberpunkRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                    outerItemGap = densityTokens.microSpacing,
                )
                val expectedTelemetryAndAccent = 3.dp +
                    68.dp * safeScale +
                    48.dp +
                    densityTokens.microSpacing +
                    railBaseGap * 2
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 66.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedTelemetryAndAccent + divider + railBaseGap
                    } else {
                        expectedTelemetryAndAccent
                    },
                    primaryItemMinHeight = resolveVerticalRailItemMinHeight(
                        fontScale = fontScale,
                        labelLineHeight = labelLineHeight,
                        compressedVerticalPadding = densityTokens.microSpacing * 2,
                        iconHeight = 16.dp,
                    ),
                    isVerticalStack = true,
                    expectedBadgedTabHeight = verticalBadgedHeight(
                        compressedVerticalPadding = densityTokens.microSpacing * 2,
                        iconHeight = 16.dp,
                    ),
                )
            }
        }
    }

    @Test
    fun railChromeBudget_coversRenderedChromeAndTriggersScrollBeforeOverflowAcrossHeightsAndFontScales() {
        assertEquals("Expected all 21 NavChrome shells in enum", 21, NavChrome.entries.size)

        val viewportHeights = listOf(520.dp, 560.dp, 600.dp, 640.dp, 680.dp, 700.dp, 768.dp, 800.dp)
        val fontScales = listOf(1.0f, 1.3f, 1.5f, 2.0f)

        for (viewportHeight in viewportHeights) {
            val mergeModes = when {
                viewportHeight <= 560.dp -> listOf(true)
                viewportHeight <= 680.dp -> listOf(true, false)
                else -> listOf(false)
            }
            for (mergeHeaderIntoRail in mergeModes) {
                for (fontScale in fontScales) {
                    val spec = resolveSpec(
                        mergeHeaderIntoRail = mergeHeaderIntoRail,
                        fontScale = fontScale,
                    )
                    val availableHeight = (viewportHeight - spec.verticalPadding).coerceAtLeast(0.dp)
                    val metrics = computeFitRailMetrics(
                        availableHeight = availableHeight,
                        itemCount = spec.itemCount,
                        baseItemHeight = spec.baseItemHeight,
                        baseHeaderHeight = spec.baseHeaderHeight,
                        baseGap = spec.baseGap,
                        primaryItemMinHeight = spec.primaryItemMinHeight,
                        minHeaderHeight = spec.minHeaderHeight,
                        extraFixedHeight = spec.extraFixedHeight,
                        fontScale = fontScale,
                    )

                    assertTrue(
                        "$chrome ($viewportHeight, merged=$mergeHeaderIntoRail, ${fontScale}x): primary itemHeight (${metrics.itemHeight}) must preserve 48dp touch target floor",
                        metrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    )

                    val budgetedChrome = metrics.headerHeight + spec.extraFixedHeight
                    assertTrue(
                        "$chrome ($viewportHeight, merged=$mergeHeaderIntoRail, ${fontScale}x): budgeted chrome ($budgetedChrome) must cover expected minimum rendered chrome (${spec.expectedMinChromeHeight})",
                        budgetedChrome >= spec.expectedMinChromeHeight - 0.01.dp,
                    )

                    if (spec.baseHeaderHeight > 0.dp) {
                        val expectedHeaderFloor = minOf(spec.baseHeaderHeight, spec.minHeaderHeight)
                        assertTrue(
                            "$chrome ($viewportHeight, merged=$mergeHeaderIntoRail, ${fontScale}x): solved headerHeight (${metrics.headerHeight}) must not shrink below floor ($expectedHeaderFloor)",
                            metrics.headerHeight >= expectedHeaderFloor,
                        )
                    }

                    val slotCount = spec.itemCount + if (spec.baseHeaderHeight > 0.dp) 1 else 0
                    val gapCount = (slotCount - 1).coerceAtLeast(0)
                    val minGap = minOf(spec.baseGap, SHELL_FIT_RAIL_MIN_GAP)
                    val minRequiredTotal = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT * spec.itemCount +
                        spec.expectedMinChromeHeight +
                        minGap * gapCount

                    if (availableHeight < minRequiredTotal - 0.01.dp) {
                        assertTrue(
                            "$chrome ($viewportHeight, merged=$mergeHeaderIntoRail, ${fontScale}x): requiresScroll must trigger when availableHeight ($availableHeight) < minRequiredTotal ($minRequiredTotal)",
                            metrics.requiresScroll,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun fourFixedShells_satisfyExplicitRegressionContracts() {
        when (chrome) {
            NavChrome.M3_EXPRESSIVE -> {
                val unmerged = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(0.dp, unmerged.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, unmerged.minHeaderHeight)
                assertEquals(4.dp, unmerged.extraFixedHeight)

                val merged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.minHeaderHeight)
                assertTrue(
                    "M3Expressive merged extraFixedHeight (${merged.extraFixedHeight}) must exceed baseline 4dp",
                    merged.extraFixedHeight > 4.dp,
                )
            }

            NavChrome.PIP_BOY -> {
                val scale10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                val scale13 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.3f)
                val scale15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                assertTrue(
                    "PipBoy 1.3x telemetry budget (${scale13.extraFixedHeight}) must exceed 1.0x (${scale10.extraFixedHeight})",
                    scale13.extraFixedHeight > scale10.extraFixedHeight + 30.dp,
                )
                assertTrue(
                    "PipBoy 1.5x telemetry budget (${scale15.extraFixedHeight}) must exceed 1.3x (${scale13.extraFixedHeight})",
                    scale15.extraFixedHeight > scale13.extraFixedHeight + 20.dp,
                )
                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                assertTrue(
                    "PipBoy merged 1.5x header (${merged15.baseHeaderHeight}) must include 48dp compact header",
                    merged15.baseHeaderHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 28.dp * 1.5f,
                )
            }

            NavChrome.LEFT_RAIL -> {
                val spec = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(0.dp, spec.extraFixedHeight)
                assertEquals(56.dp, spec.baseHeaderHeight)
                assertEquals(40.dp, spec.minHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, spec.primaryItemMinHeight)
                assertEquals(104.dp, resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true, fontScale = 1.0f))

                val metrics768 = computeFitRailMetrics(
                    availableHeight = 768.dp - spec.verticalPadding,
                    itemCount = spec.itemCount,
                    baseItemHeight = spec.baseItemHeight,
                    baseHeaderHeight = spec.baseHeaderHeight,
                    baseGap = spec.baseGap,
                    primaryItemMinHeight = spec.primaryItemMinHeight,
                    minHeaderHeight = spec.minHeaderHeight,
                    extraFixedHeight = spec.extraFixedHeight,
                )
                assertFalse(
                    "RuleAndRailShell must not prematurely require scroll at 1024x768",
                    metrics768.requiresScroll,
                )

                val metrics800 = computeFitRailMetrics(
                    availableHeight = 800.dp - spec.verticalPadding,
                    itemCount = spec.itemCount,
                    baseItemHeight = spec.baseItemHeight,
                    baseHeaderHeight = spec.baseHeaderHeight,
                    baseGap = spec.baseGap,
                    primaryItemMinHeight = spec.primaryItemMinHeight,
                    minHeaderHeight = spec.minHeaderHeight,
                    extraFixedHeight = spec.extraFixedHeight,
                )
                assertFalse(
                    "RuleAndRailShell must not require scroll at 1280x800",
                    metrics800.requiresScroll,
                )
                assertTrue(
                    "RuleAndRailShell at 1280x800 must keep itemHeight >= 58dp for two-line labels, got ${metrics800.itemHeight}",
                    metrics800.itemHeight >= 58.dp,
                )

                // Font-scaled uncompressed header budgets (64dp at 1.5x, 80dp at 2.0x; +48dp merged)
                // and compressed badged item floors (57dp at 1.5x, 72dp at 2.0x).
                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                assertEquals(64.dp, unmerged15.baseHeaderHeight)
                assertEquals(56.dp, unmerged15.minHeaderHeight)
                assertEquals(49.dp, unmerged15.primaryItemMinHeight)
                assertEquals(112.dp, merged15.baseHeaderHeight)
                assertEquals(104.dp, merged15.minHeaderHeight)

                val unmerged20 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 2.0f)
                val merged20 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 2.0f)
                assertEquals(80.dp, unmerged20.baseHeaderHeight)
                assertEquals(72.dp, unmerged20.minHeaderHeight)
                assertEquals(56.dp, unmerged20.primaryItemMinHeight)
                assertEquals(128.dp, merged20.baseHeaderHeight)
                assertEquals(120.dp, merged20.minHeaderHeight)

                // Uncompressed pass (compressionPass == 0) must budget the full 16dp + 32dp * fontScale
                // header with zero 8dp overflow deficit.
                for ((scale, specScaled, expectedHeader) in listOf(
                    Triple(1.5f, unmerged15, 64.dp),
                    Triple(2.0f, unmerged20, 80.dp),
                )) {
                    val uncompressed = computeFitRailMetrics(
                        availableHeight = 2000.dp,
                        itemCount = specScaled.itemCount,
                        baseItemHeight = specScaled.baseItemHeight,
                        baseHeaderHeight = specScaled.baseHeaderHeight,
                        baseGap = specScaled.baseGap,
                        primaryItemMinHeight = specScaled.primaryItemMinHeight,
                        minHeaderHeight = specScaled.minHeaderHeight,
                        extraFixedHeight = specScaled.extraFixedHeight,
                        fontScale = scale,
                    )
                    assertEquals(0, uncompressed.compressionPass)
                    assertEquals(expectedHeader, uncompressed.headerHeight)

                    // Just below the scaled uncompressed total (where the former 8dp-short budget
                    // falsely reported compressionPass == 0), the solver must enter compression.
                    val formerOverflowBand = computeFitRailMetrics(
                        availableHeight = uncompressed.totalHeight - 1.dp,
                        itemCount = specScaled.itemCount,
                        baseItemHeight = specScaled.baseItemHeight,
                        baseHeaderHeight = specScaled.baseHeaderHeight,
                        baseGap = specScaled.baseGap,
                        primaryItemMinHeight = specScaled.primaryItemMinHeight,
                        minHeaderHeight = specScaled.minHeaderHeight,
                        extraFixedHeight = specScaled.extraFixedHeight,
                        fontScale = scale,
                    )
                    assertTrue(
                        "RuleAndRailShell at ${scale}x must compress rather than silently overflow by 8dp",
                        formerOverflowBand.compressionPass > 0,
                    )
                }

                // Compressed badged items at 1.5x (57dp) and 2.0x (69dp) must never be clamped below
                // their rendered height (4dp padding + 18dp icon + badge top clearance + 2dp spacer + 16dp*scale).
                for ((scale, specScaled, expectedFloor) in listOf(
                    Triple(1.5f, unmerged15, 57.dp),
                    Triple(2.0f, unmerged20, 69.dp),
                )) {
                    val renderedBadgedTabHeight = 4.dp + 18.dp +
                        resolveShellTabBadgeClearance(fontScale = scale, iconSize = 18.dp).top +
                        2.dp + SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT * scale
                    assertEquals(expectedFloor, renderedBadgedTabHeight)

                    val compressed = computeFitRailMetrics(
                        availableHeight = 768.dp - specScaled.verticalPadding,
                        itemCount = specScaled.itemCount,
                        baseItemHeight = specScaled.baseItemHeight,
                        baseHeaderHeight = specScaled.baseHeaderHeight,
                        baseGap = specScaled.baseGap,
                        primaryItemMinHeight = specScaled.primaryItemMinHeight,
                        minHeaderHeight = specScaled.minHeaderHeight,
                        extraFixedHeight = specScaled.extraFixedHeight,
                        fontScale = scale,
                    )
                    assertTrue(
                        "RuleAndRailShell compressed itemHeight (${compressed.itemHeight}) at ${scale}x must cover badged tab height ($expectedFloor) without clipping",
                        compressed.itemHeight >= expectedFloor,
                    )
                }

                // Non-finite and sub-unity fontScale inputs must clamp to 1.0f.
                for (invalidScale in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.5f, 0f)) {
                    assertEquals(
                        56.dp,
                        resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = false, fontScale = invalidScale),
                    )
                    assertEquals(
                        104.dp,
                        resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail = true, fontScale = invalidScale),
                    )
                    assertEquals(
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                        resolveVerticalRailItemMinHeight(fontScale = invalidScale, interSlotSpacing = 2.dp),
                    )
                }

                // Large Type (22.dp labelSmall line height) budgets 2 * 22dp * fontScale for the 2-line wordmark.
                for ((scale, expectedUnmergedBase, expectedUnmergedMin) in listOf(
                    Triple(1.0f, 60.dp, 52.dp),
                    Triple(1.5f, 82.dp, 74.dp),
                    Triple(2.0f, 104.dp, 96.dp),
                )) {
                    assertEquals(
                        expectedUnmergedBase,
                        resolveRuleAndRailBaseHeaderHeight(
                            mergeHeaderIntoRail = false,
                            fontScale = scale,
                            labelLineHeight = 22.dp,
                        ),
                    )
                    assertEquals(
                        expectedUnmergedMin,
                        resolveRuleAndRailMinHeaderHeight(
                            mergeHeaderIntoRail = false,
                            fontScale = scale,
                            labelLineHeight = 22.dp,
                        ),
                    )
                    assertEquals(
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedBase,
                        resolveRuleAndRailBaseHeaderHeight(
                            mergeHeaderIntoRail = true,
                            fontScale = scale,
                            labelLineHeight = 22.dp,
                        ),
                    )
                    assertEquals(
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedMin,
                        resolveRuleAndRailMinHeaderHeight(
                            mergeHeaderIntoRail = true,
                            fontScale = scale,
                            labelLineHeight = 22.dp,
                        ),
                    )
                }

                // Non-positive, unspecified, infinite, or NaN labelLineHeight inputs fall back to 16.dp.
                for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
                    assertEquals(
                        64.dp,
                        resolveRuleAndRailBaseHeaderHeight(
                            mergeHeaderIntoRail = false,
                            fontScale = 1.5f,
                            labelLineHeight = invalidLineHeight,
                        ),
                    )
                    assertEquals(
                        56.dp,
                        resolveRuleAndRailMinHeaderHeight(
                            mergeHeaderIntoRail = false,
                            fontScale = 1.5f,
                            labelLineHeight = invalidLineHeight,
                        ),
                    )
                    assertEquals(
                        112.dp,
                        resolveRuleAndRailBaseHeaderHeight(
                            mergeHeaderIntoRail = true,
                            fontScale = 1.5f,
                            labelLineHeight = invalidLineHeight,
                        ),
                    )
                    assertEquals(
                        104.dp,
                        resolveRuleAndRailMinHeaderHeight(
                            mergeHeaderIntoRail = true,
                            fontScale = 1.5f,
                            labelLineHeight = invalidLineHeight,
                        ),
                    )
                }
            }

            NavChrome.FRUTIGER_AERO -> {
                val spec = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(48.dp, spec.baseHeaderHeight)
                assertEquals(48.dp, spec.minHeaderHeight)

                // Verify the former 578dp..597dp silent overflow band now triggers requiresScroll == true.
                for (availableHeightDp in 578..597) {
                    val metrics = computeFitRailMetrics(
                        availableHeight = availableHeightDp.dp,
                        itemCount = spec.itemCount,
                        baseItemHeight = spec.baseItemHeight,
                        baseHeaderHeight = spec.baseHeaderHeight,
                        baseGap = spec.baseGap,
                        minHeaderHeight = spec.minHeaderHeight,
                        extraFixedHeight = spec.extraFixedHeight,
                    )
                    assertEquals(48.dp, metrics.headerHeight)
                    assertTrue(
                        "FrutigerAeroShell must require scroll at ${availableHeightDp}dp available height (former silent overflow band)",
                        metrics.requiresScroll,
                    )
                }
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                val unmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(32.dp, unmerged10.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, unmerged10.minHeaderHeight)
                assertEquals(12.dp, unmerged10.extraFixedHeight)

                val merged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 32.dp, merged10.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, merged10.minHeaderHeight)
                assertTrue(
                    "PressEditorialShell merged 1.0x extraFixedHeight (${merged10.extraFixedHeight}) must exceed baseline 12dp",
                    merged10.extraFixedHeight > 12.dp,
                )

                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                assertTrue(
                    "PressEditorialShell unmerged 1.5x baseHeaderHeight (${unmerged15.baseHeaderHeight}) must exceed 32dp",
                    unmerged15.baseHeaderHeight > 32.dp,
                )
                assertTrue(
                    "PressEditorialShell unmerged 1.5x minHeaderHeight (${unmerged15.minHeaderHeight}) must exceed 28dp",
                    unmerged15.minHeaderHeight > SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
                )
                assertEquals(12.dp, unmerged15.extraFixedHeight)

                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + unmerged15.baseHeaderHeight,
                    merged15.baseHeaderHeight,
                )
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + unmerged15.minHeaderHeight,
                    merged15.minHeaderHeight,
                )
                assertEquals(merged10.extraFixedHeight, merged15.extraFixedHeight)

                val sanitized = resolvePressRailChromeBudget(
                    baseGap = (-4).dp,
                    mergeHeaderIntoRail = true,
                    dividerThickness = (-2).dp,
                    fontScale = Float.NaN,
                )
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 32.dp, sanitized.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, sanitized.minHeaderHeight)
                assertEquals(12.dp, sanitized.extraFixedHeight)

                val subScale = resolvePressRailChromeBudget(
                    baseGap = 0.dp,
                    mergeHeaderIntoRail = false,
                    dividerThickness = 1.dp,
                    fontScale = 0.5f,
                )
                assertEquals(32.dp, subScale.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, subScale.minHeaderHeight)
                assertEquals(12.dp, subScale.extraFixedHeight)

                val sanitizedNegativeItems = resolvePressRailChromeBudget(
                    baseGap = 0.dp,
                    mergeHeaderIntoRail = false,
                    dividerThickness = 2.dp,
                    fontScale = 1.0f,
                    highContrast = true,
                    itemCount = -5,
                )
                assertEquals(12.dp, sanitizedNegativeItems.extraFixedHeight)

                val hcUnmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f, highContrast = true)
                val hcMerged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f, highContrast = true)
                assertEquals(32.dp, hcUnmerged10.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, hcUnmerged10.minHeaderHeight)
                assertEquals(24.dp, hcUnmerged10.extraFixedHeight)
                assertEquals(merged10.extraFixedHeight + 13.dp, hcMerged10.extraFixedHeight)

                for (railHeightDp in listOf(640, 644, 648, 652)) {
                    val hcTabletMetrics = computeFitRailMetrics(
                        availableHeight = railHeightDp.dp - hcUnmerged10.verticalPadding,
                        itemCount = hcUnmerged10.itemCount,
                        baseItemHeight = hcUnmerged10.baseItemHeight,
                        baseHeaderHeight = hcUnmerged10.baseHeaderHeight,
                        baseGap = hcUnmerged10.baseGap,
                        minHeaderHeight = hcUnmerged10.minHeaderHeight,
                        extraFixedHeight = hcUnmerged10.extraFixedHeight,
                    )
                    assertTrue(
                        "PressEditorialShell high-contrast rail at ${railHeightDp}dp height must require scroll instead of clipping bottom tab",
                        hcTabletMetrics.requiresScroll,
                    )
                    assertTrue(
                        "PressEditorialShell high-contrast rail at ${railHeightDp}dp must preserve 48dp touch target floor",
                        hcTabletMetrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    )
                }

                for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                    val hcMerged = resolveSpec(mergeHeaderIntoRail = true, fontScale = scale, highContrast = true)
                    val hcCompactMetrics = computeFitRailMetrics(
                        availableHeight = 440.dp - hcMerged.verticalPadding,
                        itemCount = hcMerged.itemCount,
                        baseItemHeight = hcMerged.baseItemHeight,
                        baseHeaderHeight = hcMerged.baseHeaderHeight,
                        baseGap = hcMerged.baseGap,
                        minHeaderHeight = hcMerged.minHeaderHeight,
                        extraFixedHeight = hcMerged.extraFixedHeight,
                    )
                    assertTrue(
                        "PressEditorialShell high-contrast merged rail at 440dp ($scale) must require scroll",
                        hcCompactMetrics.requiresScroll,
                    )
                    assertTrue(
                        "PressEditorialShell high-contrast merged rail ($scale) must preserve 48dp touch target floor",
                        hcCompactMetrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    )
                    assertTrue(
                        "PressEditorialShell high-contrast budgeted chrome ($scale) must cover merged header + 2dp divider + 3dp contents rule",
                        hcCompactMetrics.headerHeight + hcMerged.extraFixedHeight >=
                            hcMerged.expectedMinChromeHeight - 0.01.dp,
                    )
                }
            }

            NavChrome.TOP_PIVOT,
            NavChrome.WIN95_CLASSIC,
            NavChrome.MAC_AQUA,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            -> {
                val unmerged = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(0.dp, unmerged.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_MIN_HEADER_HEIGHT, unmerged.minHeaderHeight)
                assertEquals(0.dp, unmerged.extraFixedHeight)

                val merged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, merged.minHeaderHeight)
                assertTrue(
                    "$chrome merged extraFixedHeight (${merged.extraFixedHeight}) must cover divider + baseGap",
                    merged.extraFixedHeight >= merged.baseGap,
                )
                assertTrue(
                    "$chrome merged chrome must reserve at least 48dp + divider + baseGap",
                    merged.baseHeaderHeight + merged.extraFixedHeight >= merged.expectedMinChromeHeight,
                )
            }

            NavChrome.SWISS_GRID -> {
                val unmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                assertEquals(56.dp, unmerged10.baseHeaderHeight)
                assertEquals(32.dp, unmerged10.minHeaderHeight)
                assertEquals(0.dp, unmerged10.extraFixedHeight)

                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                assertEquals(56.dp, unmerged15.baseHeaderHeight)
                assertEquals(48.dp, unmerged15.minHeaderHeight)
                assertEquals(0.dp, unmerged15.extraFixedHeight)

                val merged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                assertEquals(104.dp, merged10.baseHeaderHeight)
                assertEquals(80.dp, merged10.minHeaderHeight)
                assertTrue(
                    "SwissGrid merged extraFixedHeight (${merged10.extraFixedHeight}) must cover divider + 2 gaps",
                    merged10.extraFixedHeight > merged10.baseGap * 2,
                )

                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                assertEquals(104.dp, merged15.baseHeaderHeight)
                assertEquals(96.dp, merged15.minHeaderHeight)
                assertEquals(merged10.extraFixedHeight, merged15.extraFixedHeight)

                // Unmerged 768dp and 800dp tablet rails must keep fitting without scrolling.
                for (tabletHeight in listOf(768.dp, 800.dp)) {
                    val metrics = computeFitRailMetrics(
                        availableHeight = tabletHeight - unmerged10.verticalPadding,
                        itemCount = unmerged10.itemCount,
                        baseItemHeight = unmerged10.baseItemHeight,
                        baseHeaderHeight = unmerged10.baseHeaderHeight,
                        baseGap = unmerged10.baseGap,
                        minHeaderHeight = unmerged10.minHeaderHeight,
                        extraFixedHeight = unmerged10.extraFixedHeight,
                    )
                    assertFalse(
                        "SwissGridShell unmerged rail must not require scroll at $tabletHeight",
                        metrics.requiresScroll,
                    )
                }

                // Shared resolver sanitization checks for negative / non-finite / sub-1.0 inputs.
                val sanitized = resolveShellRailChromeBudget(
                    baseGap = (-4).dp,
                    mergeHeaderIntoRail = true,
                    dividerThickness = (-2).dp,
                    customBaseHeaderHeight = (-10).dp,
                    customMinHeaderHeight = (-5).dp,
                    customMinHeaderFontScaledHeight = 32.dp,
                    baseExtraFixedHeight = (-8).dp,
                    fontScale = Float.NaN,
                )
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 32.dp, sanitized.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 32.dp, sanitized.minHeaderHeight)
                assertEquals(0.dp, sanitized.extraFixedHeight)

                val subScale = resolveShellRailChromeBudget(
                    baseGap = 4.dp,
                    mergeHeaderIntoRail = false,
                    dividerThickness = 1.dp,
                    customBaseHeaderHeight = 56.dp,
                    customMinHeaderFontScaledHeight = 32.dp,
                    fontScale = 0.5f,
                )
                assertEquals(56.dp, subScale.baseHeaderHeight)
                assertEquals(32.dp, subScale.minHeaderHeight)
                assertEquals(0.dp, subScale.extraFixedHeight)

                val nonFiniteDp = resolveShellRailChromeBudget(
                    baseGap = Dp.Unspecified,
                    mergeHeaderIntoRail = true,
                    dividerThickness = Dp.Infinity,
                    customBaseHeaderHeight = Float.NaN.dp,
                    customMinHeaderFontScaledHeight = Dp.Unspecified,
                    baseExtraFixedHeight = Dp.Infinity,
                    fontScale = Float.POSITIVE_INFINITY,
                )
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, nonFiniteDp.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, nonFiniteDp.minHeaderHeight)
                assertEquals(0.dp, nonFiniteDp.extraFixedHeight)
            }

            NavChrome.COMPACT_DOCK -> {
                val standardUnmerged = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f, highContrast = false)
                val highContrastUnmerged = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f, highContrast = true)
                assertEquals(0.dp, standardUnmerged.baseHeaderHeight)
                assertEquals(0.dp, standardUnmerged.extraFixedHeight)
                assertEquals(0.dp, highContrastUnmerged.baseHeaderHeight)
                assertEquals(0.dp, highContrastUnmerged.extraFixedHeight)

                val standardMerged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f, highContrast = false)
                val highContrastMerged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f, highContrast = true)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, standardMerged.baseHeaderHeight)
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, highContrastMerged.baseHeaderHeight)
                assertEquals(1.dp + standardMerged.baseGap, standardMerged.extraFixedHeight)
                assertEquals(2.dp + highContrastMerged.baseGap, highContrastMerged.extraFixedHeight)
                assertEquals(standardMerged.extraFixedHeight + 1.dp, highContrastMerged.extraFixedHeight)
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 2.dp + highContrastMerged.baseGap,
                    highContrastMerged.expectedMinChromeHeight,
                )

                val hcCompactMetrics = computeFitRailMetrics(
                    availableHeight = 440.dp - highContrastMerged.verticalPadding,
                    itemCount = highContrastMerged.itemCount,
                    baseItemHeight = highContrastMerged.baseItemHeight,
                    baseHeaderHeight = highContrastMerged.baseHeaderHeight,
                    baseGap = highContrastMerged.baseGap,
                    minHeaderHeight = highContrastMerged.minHeaderHeight,
                    extraFixedHeight = highContrastMerged.extraFixedHeight,
                )
                assertTrue(
                    "CompactDock high-contrast merged rail at 440dp must require scroll",
                    hcCompactMetrics.requiresScroll,
                )
                assertEquals(SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT, hcCompactMetrics.headerHeight)
                assertTrue(
                    "CompactDock high-contrast merged rail must preserve 48dp touch target floor",
                    hcCompactMetrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                )
                assertTrue(
                    "CompactDock high-contrast budgeted chrome must cover 48dp + 2dp divider + gap",
                    hcCompactMetrics.headerHeight + highContrastMerged.extraFixedHeight >=
                        highContrastMerged.expectedMinChromeHeight - 0.01.dp,
                )

                // Preserve 1.0x-1.5x layout geometry by keeping primaryItemMinHeight at 48.dp.
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    resolveVerticalRailItemMinHeight(fontScale = 1.0f),
                )
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                    resolveVerticalRailItemMinHeight(fontScale = 1.5f),
                )

                // Compressed badged items at 1.5x (55dp), 1.75x (61dp), 2.0x (67dp), and 2.3x (74.2dp)
                // must never be clamped below their rendered height (4dp padding + 18dp icon
                // + badge top clearance + 16dp*scale).
                for ((scale, expectedFloor) in listOf(
                    1.5f to 55.dp,
                    1.75f to 61.dp,
                    2.0f to 67.dp,
                    2.3f to 74.2.dp,
                )) {
                    val specScaled = resolveSpec(mergeHeaderIntoRail = false, fontScale = scale, highContrast = false)
                    val renderedBadgedTabHeight = 4.dp + 18.dp +
                        resolveShellTabBadgeClearance(fontScale = scale, iconSize = 18.dp).top +
                        SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT * scale
                    assertEquals(expectedFloor.value, renderedBadgedTabHeight.value, 0.01f)

                    val compressed = computeFitRailMetrics(
                        availableHeight = 768.dp - specScaled.verticalPadding,
                        itemCount = specScaled.itemCount,
                        baseItemHeight = specScaled.baseItemHeight,
                        baseHeaderHeight = specScaled.baseHeaderHeight,
                        baseGap = specScaled.baseGap,
                        primaryItemMinHeight = specScaled.primaryItemMinHeight,
                        minHeaderHeight = specScaled.minHeaderHeight,
                        extraFixedHeight = specScaled.extraFixedHeight,
                        fontScale = scale,
                    )
                    assertTrue(
                        "CompactDockShell compressed itemHeight (${compressed.itemHeight}) at ${scale}x must cover badged tab height ($expectedFloor) without clipping",
                        compressed.itemHeight >= renderedBadgedTabHeight - 0.01.dp,
                    )
                }

                // Non-finite and sub-unity fontScale inputs must clamp to 1.0f.
                for (invalidScale in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.5f, 0f)) {
                    assertEquals(
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                        resolveVerticalRailItemMinHeight(fontScale = invalidScale),
                    )
                }
            }

            NavChrome.PSP_XMB -> {
                val standardMerged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f, highContrast = false)
                val highContrastMerged = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f, highContrast = true)
                assertEquals(0.75.dp + standardMerged.baseGap, standardMerged.extraFixedHeight)
                assertEquals(2.dp + highContrastMerged.baseGap, highContrastMerged.extraFixedHeight)
                assertEquals(standardMerged.extraFixedHeight + 1.25.dp, highContrastMerged.extraFixedHeight)
                assertEquals(
                    SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 2.dp + highContrastMerged.baseGap,
                    highContrastMerged.expectedMinChromeHeight,
                )
            }

            NavChrome.STARGATE_COMMAND -> {
                val unmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                val unmerged13 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.3f)
                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                val unmerged20 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 2.0f)
                assertEquals(20.dp, unmerged10.minHeaderHeight)
                assertEquals(26.dp, unmerged13.minHeaderHeight)
                assertEquals(30.dp, unmerged15.minHeaderHeight)
                assertEquals(40.dp, unmerged20.minHeaderHeight)

                val merged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                val merged20 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 2.0f)
                assertEquals(78.dp, merged10.baseHeaderHeight)
                assertEquals(88.dp, merged15.baseHeaderHeight)
                assertEquals(98.dp, merged20.baseHeaderHeight)
                assertEquals(merged20.baseHeaderHeight, merged20.minHeaderHeight)

                val sanitized = resolveStargateRailChromeBudget(
                    baseGap = (-4).dp,
                    mergeHeaderIntoRail = true,
                    dividerThickness = Dp.Infinity,
                    fontScale = Float.NaN,
                )
                assertEquals(78.dp, sanitized.baseHeaderHeight)
                assertEquals(78.dp, sanitized.minHeaderHeight)
                assertEquals(0.dp, sanitized.extraFixedHeight)

                val subScale = resolveStargateRailChromeBudget(
                    baseGap = 4.dp,
                    mergeHeaderIntoRail = false,
                    dividerThickness = 1.dp,
                    fontScale = 0.5f,
                )
                assertEquals(44.dp, subScale.baseHeaderHeight)
                assertEquals(20.dp, subScale.minHeaderHeight)
                assertEquals(5.dp, subScale.extraFixedHeight)

                // Large Type (24.dp labelLarge line height) scales the SGC header at 1.0x, 1.5x, and 2.0x.
                for ((scale, expectedUnmergedBase, expectedUnmergedMin) in listOf(
                    Triple(1.0f, 44.dp, 24.dp),
                    Triple(1.5f, 44.dp, 36.dp),
                    Triple(2.0f, 48.dp, 48.dp),
                )) {
                    val largeUnmerged = resolveStargateRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = false,
                        dividerThickness = 1.dp,
                        fontScale = scale,
                        headerLabelLineHeight = 24.dp,
                    )
                    assertEquals(expectedUnmergedBase, largeUnmerged.baseHeaderHeight)
                    assertEquals(expectedUnmergedMin, largeUnmerged.minHeaderHeight)

                    val largeMerged = resolveStargateRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = true,
                        dividerThickness = 1.dp,
                        fontScale = scale,
                        headerLabelLineHeight = 24.dp,
                    )
                    val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                        STARGATE_RAIL_CHEVRON_STRIP_HEIGHT +
                        expectedUnmergedMin
                    assertEquals(expectedMergedHeader, largeMerged.baseHeaderHeight)
                    assertEquals(expectedMergedHeader, largeMerged.minHeaderHeight)
                }

                // Invalid headerLabelLineHeight inputs fall back to the 20.dp baseline.
                for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
                    val fallbackUnmerged = resolveStargateRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = false,
                        dividerThickness = 1.dp,
                        fontScale = 1.5f,
                        headerLabelLineHeight = invalidLineHeight,
                    )
                    assertEquals(44.dp, fallbackUnmerged.baseHeaderHeight)
                    assertEquals(30.dp, fallbackUnmerged.minHeaderHeight)

                    val fallbackMerged = resolveStargateRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = true,
                        dividerThickness = 1.dp,
                        fontScale = 1.5f,
                        headerLabelLineHeight = invalidLineHeight,
                    )
                    assertEquals(88.dp, fallbackMerged.baseHeaderHeight)
                    assertEquals(88.dp, fallbackMerged.minHeaderHeight)
                }
            }

            NavChrome.WINAMP_CLASSIC -> {
                val unmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                val unmerged13 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.3f)
                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                val unmerged20 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 2.0f)
                assertEquals(20.dp, unmerged10.baseHeaderHeight)
                assertEquals(24.8.dp, unmerged13.baseHeaderHeight)
                assertEquals(28.dp, unmerged15.baseHeaderHeight)
                assertEquals(36.dp, unmerged20.baseHeaderHeight)

                val merged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                val merged20 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 2.0f)
                assertEquals(68.dp, merged10.baseHeaderHeight)
                assertEquals(76.dp, merged15.baseHeaderHeight)
                assertEquals(84.dp, merged20.baseHeaderHeight)
                assertEquals(merged20.baseHeaderHeight, merged20.minHeaderHeight)

                val sanitized = resolveWinampRailChromeBudget(
                    baseGap = Dp.Unspecified,
                    mergeHeaderIntoRail = true,
                    dividerThickness = (-2).dp,
                    fontScale = Float.NEGATIVE_INFINITY,
                )
                assertEquals(68.dp, sanitized.baseHeaderHeight)
                assertEquals(68.dp, sanitized.minHeaderHeight)
                assertEquals(0.dp, sanitized.extraFixedHeight)

                val subScale = resolveWinampRailChromeBudget(
                    baseGap = 4.dp,
                    mergeHeaderIntoRail = false,
                    dividerThickness = 1.dp,
                    fontScale = 0.5f,
                )
                assertEquals(20.dp, subScale.baseHeaderHeight)
                assertEquals(20.dp, subScale.minHeaderHeight)
                assertEquals(0.dp, subScale.extraFixedHeight)

                // Large Type (22.dp labelSmall line height) scales the PLAYLIST header at 1.0x, 1.5x, and 2.0x.
                for ((scale, expectedUnmergedHeader) in listOf(
                    1.0f to 26.dp,
                    1.5f to 37.dp,
                    2.0f to 48.dp,
                )) {
                    val largeUnmerged = resolveWinampRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = false,
                        dividerThickness = 1.dp,
                        fontScale = scale,
                        labelLineHeight = 22.dp,
                    )
                    assertEquals(expectedUnmergedHeader, largeUnmerged.baseHeaderHeight)
                    assertEquals(expectedUnmergedHeader, largeUnmerged.minHeaderHeight)

                    val largeMerged = resolveWinampRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = true,
                        dividerThickness = 1.dp,
                        fontScale = scale,
                        labelLineHeight = 22.dp,
                    )
                    val expectedMergedHeader = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedUnmergedHeader
                    assertEquals(expectedMergedHeader, largeMerged.baseHeaderHeight)
                    assertEquals(expectedMergedHeader, largeMerged.minHeaderHeight)
                }

                // Invalid labelLineHeight inputs fall back to the 16.dp baseline.
                for (invalidLineHeight in listOf(0.dp, (-4).dp, Dp.Unspecified, Dp.Infinity, Float.NaN.dp)) {
                    val fallbackUnmerged = resolveWinampRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = false,
                        dividerThickness = 1.dp,
                        fontScale = 1.5f,
                        labelLineHeight = invalidLineHeight,
                    )
                    assertEquals(28.dp, fallbackUnmerged.baseHeaderHeight)
                    assertEquals(28.dp, fallbackUnmerged.minHeaderHeight)

                    val fallbackMerged = resolveWinampRailChromeBudget(
                        baseGap = 4.dp,
                        mergeHeaderIntoRail = true,
                        dividerThickness = 1.dp,
                        fontScale = 1.5f,
                        labelLineHeight = invalidLineHeight,
                    )
                    assertEquals(76.dp, fallbackMerged.baseHeaderHeight)
                    assertEquals(76.dp, fallbackMerged.minHeaderHeight)
                }
            }

            NavChrome.LCARS_SPLIT_FRAME -> {
                val unmerged10 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
                val unmerged15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                val unmerged20 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 2.0f)
                assertEquals(0.dp, unmerged10.baseHeaderHeight)
                assertEquals(0.dp, unmerged15.baseHeaderHeight)
                assertEquals(0.dp, unmerged20.baseHeaderHeight)

                val merged10 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.0f)
                val merged15 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 1.5f)
                val merged20 = resolveSpec(mergeHeaderIntoRail = true, fontScale = 2.0f)
                assertEquals(72.dp, merged10.baseHeaderHeight)
                assertEquals(72.dp, merged10.minHeaderHeight)
                assertEquals(78.dp, merged15.baseHeaderHeight)
                assertEquals(78.dp, merged15.minHeaderHeight)
                assertEquals(78.dp, merged20.baseHeaderHeight)
                assertEquals(78.dp, merged20.minHeaderHeight)

                // Large Type (22.sp labelSmall line height), capped at 1.35x: 26/34/34dp badge + 4dp gap + 48dp trigger.
                assertEquals(
                    78.dp,
                    resolveLcarsRailBaseHeaderHeight(
                        mergeHeaderIntoRail = true,
                        effectiveFontScale = 1.0f,
                        labelSmallLineHeightSp = 22f,
                    ),
                )
                assertEquals(
                    86.dp,
                    resolveLcarsRailBaseHeaderHeight(
                        mergeHeaderIntoRail = true,
                        effectiveFontScale = 1.5f,
                        labelSmallLineHeightSp = 22f,
                    ),
                )
                assertEquals(
                    86.dp,
                    resolveLcarsRailBaseHeaderHeight(
                        mergeHeaderIntoRail = true,
                        effectiveFontScale = 2.0f,
                        labelSmallLineHeightSp = 22f,
                    ),
                )

                // Sanitization for non-finite, sub-unity, or non-positive inputs.
                for (invalidScale in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.5f, -1f)) {
                    assertEquals(
                        72.dp,
                        resolveLcarsRailBaseHeaderHeight(
                            mergeHeaderIntoRail = true,
                            effectiveFontScale = invalidScale,
                        ),
                    )
                }
                for (invalidLineHeight in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -12f)) {
                    assertEquals(
                        78.dp,
                        resolveLcarsRailBaseHeaderHeight(
                            mergeHeaderIntoRail = true,
                            effectiveFontScale = 1.5f,
                            labelSmallLineHeightSp = invalidLineHeight,
                        ),
                    )
                }
                for (invalidPadding in listOf((-4).dp, Dp.Unspecified, Dp.Infinity)) {
                    assertEquals(
                        72.dp,
                        resolveLcarsRailBaseHeaderHeight(
                            mergeHeaderIntoRail = true,
                            effectiveFontScale = 1.0f,
                            badgeVerticalPadding = invalidPadding,
                        ),
                    )
                }
            }

            NavChrome.CYBERPUNK -> {
                val spec15 = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.5f)
                assertEquals(66.dp, spec15.baseItemHeight)

                // Single-pass scaling: unconstrained 1.5x baseItemHeight scales linearly (ceil(66 * 1.5) = 99dp),
                // not quadratically (66 * 1.5^2 = 149dp).
                val unconstrained15 = computeFitRailMetrics(
                    availableHeight = 2000.dp,
                    itemCount = spec15.itemCount,
                    baseItemHeight = spec15.baseItemHeight,
                    baseHeaderHeight = spec15.baseHeaderHeight,
                    baseGap = spec15.baseGap,
                    minHeaderHeight = spec15.minHeaderHeight,
                    extraFixedHeight = spec15.extraFixedHeight,
                    fontScale = 1.5f,
                )
                assertEquals(99.dp, unconstrained15.itemHeight)

                val compressedNonScrolling = FitRailMetrics(
                    itemHeight = 60.dp,
                    subItemHeight = 0.dp,
                    headerHeight = 0.dp,
                    itemSpacing = 4.dp,
                    totalHeight = 764.dp,
                    requiresScroll = false,
                    compressionPass = 1,
                )
                assertTrue(
                    "Cyberpunk compressed item at 1.0x with 60dp height fits 16dp icon + 4dp padding + 32dp text",
                    canWrapCompressedRailLabel(
                        fitMetrics = compressedNonScrolling,
                        fontScale = 1.0f,
                        iconHeight = 16.dp,
                        verticalPadding = 4.dp,
                    ),
                )
                assertFalse(
                    "Cyberpunk compressed item at 1.3x with 60dp height must not wrap two lines",
                    canWrapCompressedRailLabel(
                        fitMetrics = compressedNonScrolling,
                        fontScale = 1.3f,
                        iconHeight = 16.dp,
                        verticalPadding = 4.dp,
                    ),
                )
                assertTrue(
                    "Sub-unity and NaN fontScale inputs must clamp to 1.0f in canWrapCompressedRailLabel",
                    canWrapCompressedRailLabel(
                        fitMetrics = compressedNonScrolling,
                        fontScale = Float.NaN,
                        iconHeight = 16.dp,
                        verticalPadding = 4.dp,
                    ) && canWrapCompressedRailLabel(
                        fitMetrics = compressedNonScrolling,
                        fontScale = 0.5f,
                        iconHeight = 16.dp,
                        verticalPadding = 4.dp,
                    ),
                )
            }

            else -> Unit
        }
    }

    @Test
    fun compressedLabelWrapContract_enforcesFontScaledVerticalBudget() {
        if (chrome != NavChrome.LEFT_RAIL && chrome != NavChrome.CYBERPUNK) return
        val compressed58 = FitRailMetrics(
            itemHeight = 58.dp,
            subItemHeight = 0.dp,
            headerHeight = 0.dp,
            itemSpacing = 4.dp,
            totalHeight = 740.dp,
            requiresScroll = false,
            compressionPass = 1,
        )
        val iconHeight = if (chrome == NavChrome.CYBERPUNK) 16.dp else 18.dp
        val verticalPadding = if (chrome == NavChrome.CYBERPUNK) 4.dp else 6.dp

        assertTrue(
            "$chrome compressed item at 1.0x with 58dp height must allow two-line labels",
            canWrapCompressedRailLabel(
                fitMetrics = compressed58,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
            ),
        )
        for (enlargedScale in listOf(1.3f, 1.5f, 2.0f)) {
            assertFalse(
                "$chrome compressed non-scrolling item at ${enlargedScale}x with 58dp height must fall back to single-line labels",
                canWrapCompressedRailLabel(
                    fitMetrics = compressed58,
                    fontScale = enlargedScale,
                    iconHeight = iconHeight,
                    verticalPadding = verticalPadding,
                ),
            )
            assertTrue(
                "$chrome scrolling rail at ${enlargedScale}x must remain eligible for wrapped labels",
                canWrapCompressedRailLabel(
                    fitMetrics = compressed58.copy(compressionPass = 4, requiresScroll = true),
                    fontScale = enlargedScale,
                    iconHeight = iconHeight,
                    verticalPadding = verticalPadding,
                ),
            )
        }
        assertTrue(
            "$chrome non-finite and sub-unity fontScale inputs must clamp to 1.0f",
            canWrapCompressedRailLabel(
                fitMetrics = compressed58,
                fontScale = Float.NaN,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
            ) && canWrapCompressedRailLabel(
                fitMetrics = compressed58,
                fontScale = 0.5f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
            ),
        )

        // Large Type (labelSmall.lineHeight = 22.sp) on a clamped 75dp compressed item at 1.5x:
        // both unbadged and badged items must stay single-line in CyberpunkShell and RuleAndRailShell.
        val compressed75 = FitRailMetrics(
            itemHeight = 75.dp,
            subItemHeight = 0.dp,
            headerHeight = 0.dp,
            itemSpacing = 4.dp,
            totalHeight = 980.dp,
            requiresScroll = false,
            compressionPass = 1,
        )
        val largeTypeLineHeight = if (chrome == NavChrome.CYBERPUNK) 22.dp else (22f * 0.8125f).dp
        val badgeClearance15 = resolveShellTabBadgeClearance(
            fontScale = 1.5f,
            iconSize = iconHeight,
            badgeCount = 12,
        ).top
        assertFalse(
            "$chrome unbadged 75dp compressed item at 1.5x Large Type must not wrap two lines",
            canWrapCompressedRailLabel(
                fitMetrics = compressed75,
                fontScale = 1.5f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = largeTypeLineHeight,
                badgeClearanceHeight = 0.dp,
            ),
        )
        assertFalse(
            "$chrome badged 75dp compressed item at 1.5x Large Type must not wrap two lines",
            canWrapCompressedRailLabel(
                fitMetrics = compressed75,
                fontScale = 1.5f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = largeTypeLineHeight,
                badgeClearanceHeight = badgeClearance15,
            ),
        )

        // Badge clearance alone must prevent wrapping when item height fits unbadged 2-line text
        // but does not fit icon + badge top clearance + padding + 2 scaled lines.
        val unbadgedBudgetHeight = if (chrome == NavChrome.CYBERPUNK) 52.dp else 50.dp
        val tightUnbadgedFit = compressed58.copy(itemHeight = unbadgedBudgetHeight)
        val badgeClearance10 = resolveShellTabBadgeClearance(
            fontScale = 1.0f,
            iconSize = iconHeight,
            badgeCount = 3,
        ).top
        val baseLineHeight = if (chrome == NavChrome.CYBERPUNK) 16.dp else (16f * 0.8125f).dp
        assertTrue(
            "$chrome unbadged $unbadgedBudgetHeight item at 1.0x must allow two-line wrap",
            canWrapCompressedRailLabel(
                fitMetrics = tightUnbadgedFit,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = baseLineHeight,
                badgeClearanceHeight = 0.dp,
            ),
        )
        assertFalse(
            "$chrome badged $unbadgedBudgetHeight item at 1.0x must fall back to single-line wrap",
            canWrapCompressedRailLabel(
                fitMetrics = tightUnbadgedFit,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = baseLineHeight,
                badgeClearanceHeight = badgeClearance10,
            ),
        )
        assertTrue(
            "$chrome negative/unspecified/non-finite badgeClearanceHeight must clamp to 0.dp",
            canWrapCompressedRailLabel(
                fitMetrics = tightUnbadgedFit,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = baseLineHeight,
                badgeClearanceHeight = (-10).dp,
            ) && canWrapCompressedRailLabel(
                fitMetrics = tightUnbadgedFit,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = baseLineHeight,
                badgeClearanceHeight = Dp.Unspecified,
            ) && canWrapCompressedRailLabel(
                fitMetrics = tightUnbadgedFit,
                fontScale = 1.0f,
                iconHeight = iconHeight,
                verticalPadding = verticalPadding,
                lineHeight = baseLineHeight,
                badgeClearanceHeight = Dp.Infinity,
            ),
        )

        if (chrome == NavChrome.CYBERPUNK) {
            val largeType15 = resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                labelLineHeight = 22.dp,
                stripChromeHeight = 16.dp,
            )
            val largeType20 = resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 2.0f,
                labelLineHeight = 22.dp,
                stripChromeHeight = 16.dp,
            )
            val largeType15Paused = resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 1.5f,
                labelLineHeight = 22.dp,
                stripChromeHeight = 16.dp,
                isTelemetryPaused = true,
            )
            val largeType20Paused = resolveCyberpunkRailChromeBudget(
                baseGap = 4.dp,
                mergeHeaderIntoRail = false,
                dividerThickness = 1.dp,
                fontScale = 2.0f,
                labelLineHeight = 22.dp,
                stripChromeHeight = 16.dp,
                isTelemetryPaused = true,
            )
            // extraFixedHeight = 3dp top accent + telemetryStripHeight + 2 * 4dp gaps
            val stripBudget15 = largeType15.extraFixedHeight - 11.dp
            val stripBudget20 = largeType20.extraFixedHeight - 11.dp
            val stripBudget15Paused = largeType15Paused.extraFixedHeight - 11.dp
            val stripBudget20Paused = largeType20Paused.extraFixedHeight - 11.dp
            assertTrue(
                "Cyberpunk Large Type 1.5x telemetry strip budget ($stripBudget15) must be >= 264.dp",
                stripBudget15 >= 264.dp,
            )
            assertTrue(
                "Cyberpunk Large Type 2.0x telemetry strip budget ($stripBudget20) must be >= 330.dp",
                stripBudget20 >= 330.dp,
            )
            assertTrue(
                "Cyberpunk Large Type 1.5x paused telemetry strip budget ($stripBudget15Paused) must be >= 305.dp",
                stripBudget15Paused >= 305.dp,
            )
            assertTrue(
                "Cyberpunk Large Type 2.0x paused telemetry strip budget ($stripBudget20Paused) must be >= 382.dp",
                stripBudget20Paused >= 382.dp,
            )
        }
    }

    @Test
    fun largeTypeAndBadgedVerticalStackFloors_preventClippingAndEnableScrollWhenNeeded() {
        val probeSpec = resolveSpec(mergeHeaderIntoRail = false, fontScale = 1.0f)
        if (!probeSpec.isVerticalStack) return

        for (labelLineHeight in listOf(SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT, 22.dp)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                val spec = resolveSpec(
                    mergeHeaderIntoRail = false,
                    fontScale = fontScale,
                    labelLineHeight = labelLineHeight,
                )
                val availableHeight = (768.dp - spec.verticalPadding).coerceAtLeast(0.dp)
                val metrics = computeFitRailMetrics(
                    availableHeight = availableHeight,
                    itemCount = spec.itemCount,
                    baseItemHeight = spec.baseItemHeight,
                    baseHeaderHeight = spec.baseHeaderHeight,
                    baseGap = spec.baseGap,
                    primaryItemMinHeight = spec.primaryItemMinHeight,
                    minHeaderHeight = spec.minHeaderHeight,
                    extraFixedHeight = spec.extraFixedHeight,
                    fontScale = fontScale,
                    labelLineHeight = labelLineHeight,
                )
                assertTrue(
                    "$chrome (lineHeight=$labelLineHeight, ${fontScale}x): solved itemHeight (${metrics.itemHeight}) must cover badged vertical stack height (${spec.expectedBadgedTabHeight})",
                    metrics.itemHeight >= spec.expectedBadgedTabHeight - 0.01.dp,
                )
                assertTrue(
                    "$chrome (lineHeight=$labelLineHeight, ${fontScale}x): solved itemHeight (${metrics.itemHeight}) must preserve 48dp touch target floor",
                    metrics.itemHeight >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
                )
                if (labelLineHeight == 22.dp && fontScale >= 1.5f) {
                    assertTrue(
                        "$chrome (Large Type 22dp, ${fontScale}x) at 768dp must set requiresScroll=true when badged items exceed viewport (total=${metrics.totalHeight}, avail=$availableHeight)",
                        metrics.requiresScroll,
                    )
                }
            }
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun shells(): List<Array<Any>> = NavChrome.entries.map { arrayOf(it) }
    }
}
