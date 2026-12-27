package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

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
    )

    private fun resolveSpec(
        mergeHeaderIntoRail: Boolean,
        fontScale: Float,
        highContrast: Boolean = false,
    ): ShellRailBudgetSpec {
        val pack = LayoutPacks.ALL.first { it.navChrome == chrome }
        val packGeometry = LpLayoutModel.geometryFor(pack.key)
        val spacingUnit = pack.spacingUnit
        val listSpacing = pack.look.gap
        val panelGap = packGeometry.panelGapDp.dp
        val defaultItemCount = NavDestination.ALL_ITEMS.size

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
                val baseHeader = resolveLcarsRailBaseHeaderHeight(mergeHeaderIntoRail)
                val minHeader = if (mergeHeaderIntoRail) baseHeader else SHELL_FIT_RAIL_MIN_HEADER_HEIGHT
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 58.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.6f).coerceIn(4.dp, 8.dp) * 2,
                    baseHeaderHeight = baseHeader,
                    minHeaderHeight = minHeader,
                    extraFixedHeight = 0.dp,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT else 0.dp,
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
                val minHeader = resolveRuleAndRailMinHeaderHeight(
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    fontScale = fontScale,
                )
                val baseHeader = maxOf(
                    resolveRuleAndRailBaseHeaderHeight(mergeHeaderIntoRail),
                    minHeader,
                )
                val wordmarkMin = 8.dp + 32.dp * fontScale.coerceAtLeast(1f)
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
                )
            }

            NavChrome.BOTTOM_EDITORIAL -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(0.dp, 6.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth)
                val safeScale = fontScale.coerceAtLeast(1f)
                val budget = resolvePressRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                    fontScale = safeScale,
                )
                val contentsRuleThickness = (divider * 1.5f).coerceAtLeast(1.5.dp)
                val expectedContentsMin = maxOf(
                    SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
                    16.dp * safeScale + contentsRuleThickness + 4.dp,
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
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + expectedContentsMin + 12.dp + divider + railBaseGap * 2
                    } else {
                        expectedContentsMin + 12.dp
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
                    baseItemHeight = 48.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = expectedHeader + expectedHeaderExtra + expectedTelemetry,
                )
            }

            NavChrome.STARGATE_COMMAND -> {
                val railBaseGap = (panelGap * 0.75f).coerceIn(4.dp, 8.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.25.dp)
                val budget = resolveStargateRailChromeBudget(
                    baseGap = railBaseGap,
                    mergeHeaderIntoRail = mergeHeaderIntoRail,
                    dividerThickness = divider,
                )
                ShellRailBudgetSpec(
                    itemCount = defaultItemCount,
                    baseItemHeight = 68.dp,
                    baseGap = railBaseGap,
                    verticalPadding = (spacingUnit * 0.75f).coerceIn(6.dp, 10.dp) * 2,
                    baseHeaderHeight = budget.baseHeaderHeight,
                    minHeaderHeight = budget.minHeaderHeight,
                    extraFixedHeight = budget.extraFixedHeight,
                    expectedMinChromeHeight = if (mergeHeaderIntoRail) {
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
                            20.dp +
                            STARGATE_RAIL_CHEVRON_STRIP_HEIGHT +
                            divider * 2 +
                            railBaseGap * 4
                    } else {
                        20.dp + divider + railBaseGap
                    },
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
                )
            }

            NavChrome.WINAMP_CLASSIC -> {
                val railBaseGap = (panelGap * 0.5f).coerceIn(2.dp, 4.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 1.dp)
                val budget = resolveWinampRailChromeBudget(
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
                        SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + 20.dp + divider + railBaseGap * 2
                    } else {
                        20.dp
                    },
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
                )
            }

            NavChrome.PSP_XMB -> {
                val railBaseGap = panelGap.coerceIn(6.dp, 12.dp)
                val divider = resolveShellRuleWidth(pack.borderWidth, fallback = 0.75.dp)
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
                )
                val expectedTelemetryAndAccent = 3.dp + 68.dp * safeScale + railBaseGap * 2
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
                )
            }
        }
    }

    @Test
    fun railChromeBudget_coversRenderedChromeAndTriggersScrollBeforeOverflowAcrossHeightsAndFontScales() {
        assertEquals("Expected all 21 NavChrome shells in enum", 21, NavChrome.entries.size)

        val viewportHeights = listOf(520.dp, 560.dp, 600.dp, 640.dp, 680.dp, 700.dp, 768.dp, 800.dp)
        val fontScales = listOf(1.0f, 1.3f, 1.5f)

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
                        minHeaderHeight = spec.minHeaderHeight,
                        extraFixedHeight = spec.extraFixedHeight,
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
                assertEquals(40.dp, spec.minHeaderHeight)

                val metrics768 = computeFitRailMetrics(
                    availableHeight = 768.dp - spec.verticalPadding,
                    itemCount = spec.itemCount,
                    baseItemHeight = spec.baseItemHeight,
                    baseHeaderHeight = spec.baseHeaderHeight,
                    baseGap = spec.baseGap,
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
            }

            else -> Unit
        }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun shells(): List<Array<Any>> = NavChrome.entries.map { arrayOf(it) }
    }
}
