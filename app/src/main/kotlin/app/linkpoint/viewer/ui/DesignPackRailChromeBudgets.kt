package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider

private val PIPBOY_RAIL_HEADER_LABEL_HEIGHT = 28.dp
private val PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT = 168.dp

/**
 * Fixed vertical chrome budget passed from [PipBoyConsoleShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the font-scaled `PIP-OS` label, divider rules, extra
 * `Column` gaps, conditional 48dp [ShellCompactRailHeaderSection], and font-scaled
 * `PipBoyRailTelemetryBlock`.
 */
@Immutable
internal data class PipBoyRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolvePipBoyRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dockTelemetryInRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
): PipBoyRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val headerLabelHeight = PIPBOY_RAIL_HEADER_LABEL_HEIGHT * safeFontScale
    val telemetryFixedHeight = if (dockTelemetryInRail) {
        PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT * safeFontScale + safeDivider + safeGap * 2
    } else {
        0.dp
    }
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + headerLabelHeight
        PipBoyRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider * 2 + safeGap * 3 + telemetryFixedHeight,
        )
    } else {
        PipBoyRailChromeBudget(
            baseHeaderHeight = headerLabelHeight,
            minHeaderHeight = headerLabelHeight,
            extraFixedHeight = safeDivider + safeGap + telemetryFixedHeight,
        )
    }
}

private val STARGATE_RAIL_HEADER_LABEL_HEIGHT = 20.dp
private val STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT = 44.dp

/**
 * Fixed vertical chrome budget passed from [StargateCommandShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the `SGC` label, horizontal divider(s), uncounted `Column`
 * gaps, and, when compact landscape mode merges the top bar into the rail, the 48dp
 * [ShellCompactRailHeaderSection].
 */
@Immutable
internal data class StargateRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveStargateRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): StargateRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        val mergedHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + STARGATE_RAIL_HEADER_LABEL_HEIGHT
        StargateRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider * 2 + safeGap * 3,
        )
    } else {
        StargateRailChromeBudget(
            baseHeaderHeight = STARGATE_RAIL_UNMERGED_BASE_HEADER_HEIGHT,
            minHeaderHeight = STARGATE_RAIL_HEADER_LABEL_HEIGHT,
            extraFixedHeight = safeDivider + safeGap,
        )
    }
}

/**
 * Explicit vertical chrome budget for [LiquidGlassShell]'s floating start rail so
 * [computeFitRailMetrics] accounts for the conditional 48dp [ShellCompactRailHeaderSection],
 * divider thickness, and extra `Column` gap when the top header is merged into the rail.
 */
@Immutable
internal data class LiquidGlassRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveLiquidGlassRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): LiquidGlassRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the divider thickness and its 1 remaining uncounted Column gap.
        LiquidGlassRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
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
 * [computeFitRailMetrics] accounts for the conditional 48dp [ShellCompactRailHeaderSection],
 * [ThemedHorizontalDivider], and extra `Column` gap when the top header merges into the rail.
 */
@Immutable
internal data class M3ExpressiveRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

internal fun resolveM3ExpressiveRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
): M3ExpressiveRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    return if (mergeHeaderIntoRail) {
        // baseHeaderHeight accounts for the 48dp ShellCompactRailHeaderSection trigger and 1 Column gap;
        // extraFixedHeight adds the baseline buffer, divider thickness, and the 1 remaining uncounted Column gap.
        M3ExpressiveRailChromeBudget(
            baseHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
            minHeaderHeight = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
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
