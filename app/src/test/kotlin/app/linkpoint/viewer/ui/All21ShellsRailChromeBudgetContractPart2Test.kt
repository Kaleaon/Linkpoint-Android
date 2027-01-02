package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.LCARS_ELBOW_LABEL_MAX_FONT_SCALE
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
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
class All21ShellsRailChromeBudgetContractPart2Test(
    private val chrome: NavChrome,
) {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
