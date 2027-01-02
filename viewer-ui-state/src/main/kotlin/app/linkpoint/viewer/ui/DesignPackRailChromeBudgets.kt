package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val STARGATE_RAIL_HEADER_LABEL_HEIGHT = 20.dp
private val STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT = 44.dp
val STARGATE_RAIL_CHEVRON_STRIP_HEIGHT = 10.dp

/**
 * Fixed vertical chrome budget passed from [StargateCommandShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the `SGC` label, horizontal divider(s), uncounted `Column`
 * gaps, and, when compact landscape mode merges the top bar into the rail, the 48dp
 * [ShellCompactRailHeaderSection] and compact [StargateChevronStrip].
 */
@Immutable
data class StargateRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveStargateRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    headerLabelLineHeight: Dp = STARGATE_RAIL_HEADER_LABEL_HEIGHT,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): StargateRailChromeBudget {
    val safeGap = sanitizeShellRailBudgetDp(baseGap)
    val safeDivider = sanitizeShellRailBudgetDp(dividerThickness)
    val safeHeaderLabelLineHeight = sanitizeShellRailBudgetDp(headerLabelLineHeight)
        .let { if (it > 0.dp) it else STARGATE_RAIL_HEADER_LABEL_HEIGHT }
    val shared = if (mergeHeaderIntoRail) {
        resolveShellRailChromeBudget(
            baseGap = safeGap,
            mergeHeaderIntoRail = true,
            dividerThickness = safeDivider,
            customMinHeaderHeight = STARGATE_RAIL_CHEVRON_STRIP_HEIGHT,
            customMinHeaderFontScaledHeight = safeHeaderLabelLineHeight,
            baseExtraFixedHeight = safeDivider + safeGap * 2,
            fontScale = fontScale,
            activeSafetyPillCount = activeSafetyPillCount,
            safetyPillSpacing = safetyPillSpacing,
        )
    } else {
        resolveShellRailChromeBudget(
            baseGap = safeGap,
            mergeHeaderIntoRail = false,
            dividerThickness = safeDivider,
            customBaseHeaderHeight = STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT,
            customMinHeaderFontScaledHeight = safeHeaderLabelLineHeight,
            baseExtraFixedHeight = safeDivider + safeGap,
            fontScale = fontScale,
            activeSafetyPillCount = activeSafetyPillCount,
            safetyPillSpacing = safetyPillSpacing,
        )
    }
    return StargateRailChromeBudget(
        baseHeaderHeight = shared.baseHeaderHeight,
        minHeaderHeight = shared.minHeaderHeight,
        extraFixedHeight = shared.extraFixedHeight,
    )
}

/**
 * Explicit vertical chrome budget for [LiquidGlassShell]'s floating start rail so
 * [computeFitRailMetrics] accounts for the conditional [ShellCompactRailHeaderSection] (48dp
 * baseline plus active safety pills), divider thickness, and extra `Column` gap when the top
 * header is merged into the rail.
 */
@Immutable
data class LiquidGlassRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveLiquidGlassRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): LiquidGlassRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        // baseHeaderHeight accounts for the ShellCompactRailHeaderSection (48dp trigger + active
        // safety pills) and 1 Column gap; extraFixedHeight adds the divider thickness and its 1
        // remaining uncounted Column gap.
        LiquidGlassRailChromeBudget(
            baseHeaderHeight = compactHeaderHeight,
            minHeaderHeight = compactHeaderHeight,
            extraFixedHeight = safeDivider + safeGap,
        )
    } else {
        LiquidGlassRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = 0.dp,
        )
    }
}

private val M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT = 4.dp

/**
 * Fixed vertical chrome budget passed from [M3ExpressiveShell] to [AdaptiveM3NavigationRail] so
 * [computeFitRailMetrics] accounts for the conditional [ShellCompactRailHeaderSection] (48dp
 * baseline plus active safety pills), [ThemedHorizontalDivider], and extra `Column` gap when the
 * top header merges into the rail.
 */
@Immutable
data class M3ExpressiveRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveM3ExpressiveRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): M3ExpressiveRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        // baseHeaderHeight accounts for the ShellCompactRailHeaderSection (48dp trigger + active
        // safety pills) and 1 Column gap; extraFixedHeight adds the baseline buffer, divider
        // thickness, and the 1 remaining uncounted Column gap.
        M3ExpressiveRailChromeBudget(
            baseHeaderHeight = compactHeaderHeight,
            minHeaderHeight = compactHeaderHeight,
            extraFixedHeight = M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT + safeDivider + safeGap,
        )
    } else {
        M3ExpressiveRailChromeBudget(
            baseHeaderHeight = 0.dp,
            minHeaderHeight = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = M3_EXPRESSIVE_RAIL_BASE_EXTRA_FIXED_HEIGHT,
        )
    }
}
