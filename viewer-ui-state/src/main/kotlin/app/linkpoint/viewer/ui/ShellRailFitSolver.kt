package app.linkpoint.viewer.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isFinite
import androidx.compose.ui.unit.isSpecified
import kotlin.math.ceil
import kotlin.math.floor

val SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT = 52.dp
val SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT = 48.dp
val SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT = 48.dp
val SHELL_FIT_RAIL_DENSE_MIN_HEIGHT = 30.dp
val SHELL_FIT_RAIL_MIN_GAP = 2.dp
val SHELL_FIT_RAIL_MIN_HEADER_HEIGHT = 28.dp
val SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT = 16.dp
val SHELL_RAIL_OVERFLOW_CONTROL_HEIGHT = 24.dp
val SHELL_COMPACT_RAIL_HEADER_STACK_GAP: Dp = 4.dp

/**
 * Computes the rendered vertical height of [ShellCompactRailHeaderSection] (excluding any optional
 * `topContent` badge) for [activeSafetyPillCount] stacked `48.dp` safety pills plus the `48.dp`
 * overflow menu trigger separated by [pillSpacing].
 */
fun resolveCompactRailHeaderSectionHeight(
    activeSafetyPillCount: Int = 0,
    pillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Dp {
    val safePillCount = activeSafetyPillCount.coerceAtLeast(0)
    val safeSpacing = sanitizeShellRailBudgetDp(pillSpacing)
    return SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT +
        (SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT + safeSpacing) * safePillCount
}

/**
 * Fixed vertical chrome budget passed from wide-screen shells to [ScrollableShellRail] or
 * [DecoratedScrollableShellRail] so [computeFitRailMetrics] accounts for conditional merged
 * [ShellCompactRailHeaderSection] headers, dividers, uncounted `Column` spacing gaps, and optional
 * persistent header or wordmark chrome.
 */
@Immutable
data class ShellRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun sanitizeShellRailBudgetDp(value: Dp): Dp = if (value.isSpecified && value.isFinite) value.coerceAtLeast(0.dp) else 0.dp

/**
 * Computes the font- and typography-scaled floor increment added to rail item minimum heights
 * when [fontScale] or [labelLineHeight] expands single-line `labelSmall` text above the baseline
 * [SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT] (`16.dp`).
 *
 * Non-finite or `< 1f` [fontScale] values are clamped to `1f`, and non-positive, unspecified, or
 * non-finite [labelLineHeight] values fall back to [SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT].
 */
fun resolveShellRailScaledFloorIncrement(
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
): Dp {
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeLabelLineHeight = sanitizeShellRailBudgetDp(labelLineHeight)
        .let { if (it > 0.dp) it else SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT }
    val textHeightGrowth = (safeLabelLineHeight * safeFontScale - SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT)
        .coerceAtLeast(0.dp)
    return if (textHeightGrowth > 0.dp) {
        ceil(textHeightGrowth.value.toDouble()).toFloat().dp
    } else {
        0.dp
    }
}

/**
 * Shared rail chrome budget resolver for wide-screen shells rendering a conditional
 * [ShellCompactRailHeaderSection] + [ThemedHorizontalDivider] and/or a persistent custom header
 * (such as [ShellStackedRailWordmark]).
 *
 * Negative, unspecified, or non-finite [Dp] inputs are clamped to `0.dp`, and non-finite or `< 1f`
 * [fontScale] values are clamped to `1f`.
 *
 * Because [computeFitRailMetrics] allocates at most 1 header slot (and therefore 1 header-to-item
 * gap), each additional fixed child rendered inside the rail `Column` when [mergeHeaderIntoRail]
 * is `true` adds 1 uncounted `Column` spacing gap to [ShellRailChromeBudget.extraFixedHeight]:
 * - With no persistent custom header and a merged divider (`hasMergedDivider = true`),
 *   `extraFixedHeight` includes `dividerThickness + baseGap`.
 * - With a persistent custom header and a merged divider, `extraFixedHeight` includes
 *   `dividerThickness + baseGap * 2`.
 */
fun resolveShellRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp = 0.dp,
    hasMergedDivider: Boolean = true,
    customBaseHeaderHeight: Dp = 0.dp,
    customMinHeaderHeight: Dp = 0.dp,
    customMinHeaderFontScaledHeight: Dp = 0.dp,
    baseExtraFixedHeight: Dp = 0.dp,
    fontScale: Float = 1f,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): ShellRailChromeBudget {
    val safeGap = sanitizeShellRailBudgetDp(baseGap)
    val safeDivider = sanitizeShellRailBudgetDp(dividerThickness)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeBaseExtraFixed = sanitizeShellRailBudgetDp(baseExtraFixedHeight)

    val safeCustomMinHeader = sanitizeShellRailBudgetDp(customMinHeaderHeight) +
        sanitizeShellRailBudgetDp(customMinHeaderFontScaledHeight) * safeFontScale
    val safeCustomBaseHeader = maxOf(
        sanitizeShellRailBudgetDp(customBaseHeaderHeight),
        safeCustomMinHeader,
    )
    val hasCustomHeader = safeCustomBaseHeader > 0.dp

    if (!mergeHeaderIntoRail) {
        return ShellRailChromeBudget(
            baseHeaderHeight = safeCustomBaseHeader,
            minHeaderHeight = if (hasCustomHeader) safeCustomMinHeader else SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
            extraFixedHeight = safeBaseExtraFixed,
        )
    }

    val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
        activeSafetyPillCount = activeSafetyPillCount,
        pillSpacing = safetyPillSpacing,
    )
    val uncountedGaps = (if (hasMergedDivider) 1 else 0) + (if (hasCustomHeader) 1 else 0)
    val mergedDividerHeight = if (hasMergedDivider) safeDivider else 0.dp
    return ShellRailChromeBudget(
        baseHeaderHeight = compactHeaderHeight + safeCustomBaseHeader,
        minHeaderHeight = compactHeaderHeight + safeCustomMinHeader,
        extraFixedHeight = safeBaseExtraFixed + mergedDividerHeight + safeGap * uncountedGaps,
    )
}

/**
 * Solved vertical layout budget for a wide-screen navigation rail produced by [computeFitRailMetrics].
 */
data class FitRailMetrics(
    val itemHeight: Dp,
    val subItemHeight: Dp,
    val headerHeight: Dp,
    val itemSpacing: Dp,
    val totalHeight: Dp,
    val requiresScroll: Boolean,
    val compressionPass: Int,
)

val ShellRailFitMetricsKey: SemanticsPropertyKey<FitRailMetrics> =
    SemanticsPropertyKey("ShellRailFitMetrics")

var SemanticsPropertyReceiver.shellRailFitMetrics: FitRailMetrics by ShellRailFitMetricsKey

/**
 * Pure four-pass vertical rail height solver modeled on `fitRailHeights` in `linkpoint-design`
 * (`docs/react/src/components/ConsoleFrame.jsx`).
 *
 * When total content height exceeds [availableHeight]:
 * - Pass 1 scales item and sub-item heights proportionally down to [primaryItemMinHeight] /
 *   [primarySubItemMinHeight].
 * - Pass 2 reduces inter-item gap down to [minGap] (`2.dp`).
 * - Pass 3 reduces header or arm height down to [minHeaderHeight] (`28.dp`) when present.
 * - Pass 4 scales item and sub-item heights down to [secondaryItemMinHeight] /
 *   [secondarySubItemMinHeight] and sets [FitRailMetrics.requiresScroll] if content still overflows.
 */
fun computeFitRailMetrics(
    availableHeight: Dp,
    itemCount: Int,
    subItemCount: Int = 0,
    baseItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_ITEM_HEIGHT,
    baseSubItemHeight: Dp = SHELL_FIT_RAIL_DEFAULT_SUB_ITEM_HEIGHT,
    baseHeaderHeight: Dp = 0.dp,
    baseGap: Dp = 4.dp,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    primarySubItemMinHeight: Dp = 44.dp,
    minGap: Dp = SHELL_FIT_RAIL_MIN_GAP,
    minHeaderHeight: Dp = SHELL_FIT_RAIL_MIN_HEADER_HEIGHT,
    secondaryItemMinHeight: Dp = primaryItemMinHeight,
    secondarySubItemMinHeight: Dp = primarySubItemMinHeight,
    extraFixedHeight: Dp = 0.dp,
    pinnedPrimaryItemCount: Int = 0,
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
): FitRailMetrics {
    val safeItemCount = itemCount.coerceAtLeast(0)
    val safeSubCount = subItemCount.coerceAtLeast(0)
    val safePinnedCount = pinnedPrimaryItemCount.coerceIn(0, safeItemCount)
    val compressibleItemCount = safeItemCount - safePinnedCount
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val fontScaleDelta = safeFontScale - 1f
    val scaledFloorIncrement = resolveShellRailScaledFloorIncrement(
        fontScale = safeFontScale,
        labelLineHeight = labelLineHeight,
    )
    val scaledPrimaryItemMin = primaryItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val scaledPrimarySubMin = primarySubItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val rawBaseItem = baseItemHeight.coerceAtLeast(0.dp)
    val safeBaseItem = if (rawBaseItem > 0.dp) {
        val scaledBase = if (fontScaleDelta > 0f) {
            ceil((rawBaseItem.value * safeFontScale).toDouble()).toFloat().dp
        } else {
            rawBaseItem
        }
        if (rawBaseItem >= SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT) {
            maxOf(scaledBase, scaledPrimaryItemMin)
        } else {
            scaledBase
        }
    } else {
        0.dp
    }
    val rawBaseSub = if (safeSubCount > 0) baseSubItemHeight.coerceAtLeast(0.dp) else 0.dp
    val safeBaseSub = if (rawBaseSub > 0.dp && fontScaleDelta > 0f) {
        ceil((rawBaseSub.value * safeFontScale).toDouble()).toFloat().dp
    } else {
        rawBaseSub
    }
    val safeBaseHeader = baseHeaderHeight.coerceAtLeast(0.dp)
    val safeBaseGap = baseGap.coerceAtLeast(0.dp)
    val safeExtraFixed = extraFixedHeight.coerceAtLeast(0.dp)

    val totalSlots = safeItemCount + safeSubCount + (if (safeBaseHeader > 0.dp) 1 else 0)
    val gapCount = (totalSlots - 1).coerceAtLeast(0)

    fun calcTotal(
        itemH: Dp,
        subH: Dp,
        headerH: Dp,
        gap: Dp,
        pinnedItemH: Dp = itemH,
    ): Dp = pinnedItemH * safePinnedCount +
        itemH * compressibleItemCount +
        subH * safeSubCount +
        headerH +
        gap * gapCount +
        safeExtraFixed

    var itemH = safeBaseItem
    var subH = safeBaseSub
    var headerH = safeBaseHeader
    var gap = safeBaseGap
    var total = calcTotal(itemH, subH, headerH, gap)

    if (!availableHeight.isSpecified || !availableHeight.isFinite || total <= availableHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 0,
        )
    }

    val targetHeight = availableHeight.coerceAtLeast(0.dp)

    // Pass 1: proportionally compress item & sub-item heights down to primary floors.
    val primaryItemFloor = minOf(safeBaseItem, scaledPrimaryItemMin)
    val primarySubFloor = if (safeSubCount > 0) minOf(safeBaseSub, scaledPrimarySubMin) else 0.dp
    val pass1Fixed = headerH + gap * gapCount + safeExtraFixed
    val pass1Budget = (targetHeight - pass1Fixed).coerceAtLeast(0.dp)
    val baseItemsTotal = safeBaseItem * safeItemCount + safeBaseSub * safeSubCount
    if (baseItemsTotal > 0.dp) {
        val scale = (pass1Budget.value / baseItemsTotal.value).coerceIn(0f, 1f)
        itemH = floor((safeBaseItem * scale).value.toDouble()).toFloat().dp.coerceIn(primaryItemFloor, safeBaseItem)
        if (safeSubCount > 0) {
            subH = floor((safeBaseSub * scale).value.toDouble()).toFloat().dp.coerceIn(primarySubFloor, safeBaseSub)
        }
    }
    total = calcTotal(itemH, subH, headerH, gap)
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 1,
        )
    }

    // Pass 2: compress inter-item gap down to minGap (default 2.dp).
    val gapFloor = minOf(gap, minGap.coerceAtLeast(0.dp))
    if (gapCount > 0 && gap > gapFloor) {
        val excess = total - targetHeight
        val reductionPerGap = excess / gapCount
        gap = floor((gap - reductionPerGap).value.toDouble()).toFloat().dp.coerceIn(gapFloor, gap)
        total = calcTotal(itemH, subH, headerH, gap)
    }
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 2,
        )
    }

    // Pass 3: compress header / arm height down to minHeaderHeight (default 28.dp) when present.
    val headerFloor = minOf(headerH, minHeaderHeight.coerceAtLeast(0.dp))
    if (headerH > headerFloor) {
        val excess = total - targetHeight
        headerH = floor((headerH - excess).value.toDouble()).toFloat().dp.coerceIn(headerFloor, headerH)
        total = calcTotal(itemH, subH, headerH, gap)
    }
    if (total <= targetHeight) {
        return FitRailMetrics(
            itemHeight = itemH,
            subItemHeight = subH,
            headerHeight = headerH,
            itemSpacing = gap,
            totalHeight = total,
            requiresScroll = false,
            compressionPass = 3,
        )
    }

    // Pass 4: proportionally compress non-pinned item & sub-item heights down to secondary minimum floors,
    // keeping pinned active primary items budgeted at their Pass 1-3 floor height.
    val pinnedItemH = itemH
    val scaledSecondaryItemMin = secondaryItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val scaledSecondarySubMin = secondarySubItemMinHeight.coerceAtLeast(0.dp).let {
        if (it > 0.dp) it + scaledFloorIncrement else 0.dp
    }
    val secondaryItemFloor = minOf(itemH, scaledSecondaryItemMin)
    val secondarySubFloor = if (safeSubCount > 0) minOf(subH, scaledSecondarySubMin) else 0.dp
    val pass4Fixed = headerH + gap * gapCount + safeExtraFixed + pinnedItemH * safePinnedCount
    val pass4Budget = (targetHeight - pass4Fixed).coerceAtLeast(0.dp)
    val currentItemsTotal = itemH * compressibleItemCount + subH * safeSubCount
    if (currentItemsTotal > 0.dp) {
        val scale = (pass4Budget.value / currentItemsTotal.value).coerceIn(0f, 1f)
        if (compressibleItemCount > 0) {
            itemH = floor((itemH * scale).value.toDouble()).toFloat().dp.coerceIn(secondaryItemFloor, itemH)
        }
        if (safeSubCount > 0) {
            subH = floor((subH * scale).value.toDouble()).toFloat().dp.coerceIn(secondarySubFloor, subH)
        }
    }
    total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    if (total > targetHeight && compressibleItemCount > 0 && itemH > secondaryItemFloor) {
        val excess = total - targetHeight
        itemH = floor((itemH - excess / compressibleItemCount).value.toDouble()).toFloat().dp.coerceIn(secondaryItemFloor, itemH)
        total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    }
    if (total > targetHeight && safeSubCount > 0 && subH > secondarySubFloor) {
        val excess = total - targetHeight
        subH = floor((subH - excess / safeSubCount).value.toDouble()).toFloat().dp.coerceIn(secondarySubFloor, subH)
        total = calcTotal(itemH, subH, headerH, gap, pinnedItemH = pinnedItemH)
    }
    return FitRailMetrics(
        itemHeight = itemH,
        subItemHeight = subH,
        headerHeight = headerH,
        itemSpacing = gap,
        totalHeight = total,
        requiresScroll = total > targetHeight,
        compressionPass = 4,
    )
}

/**
 * Returns `true` when a rail item has enough vertical budget to render a two-line label without
 * vertical clipping.
 *
 * When the rail is uncompressed (`compressionPass == 0`) or scrolling (`requiresScroll == true`),
 * `railItemModifier` uses `defaultMinSize` rather than capping `maxHeight = itemHeight`, so items
 * can grow vertically to fit wrapped labels. When compressed and non-scrolling, `railItemModifier`
 * enforces an exact `heightIn(min = itemHeight, max = itemHeight)` cap, so two-line wrapping is
 * enabled only when [FitRailMetrics.itemHeight] fits [iconHeight], [badgeClearanceHeight],
 * [verticalPadding], and two font-scaled text lines of [lineHeight].
 *
 * Unit contract:
 * - [lineHeight] is the unscaled `Dp` equivalent of the active text style's `sp` line height
 *   (for example `22.dp` for `22.sp`), scaled once by [fontScale] inside this helper.
 * - [badgeClearanceHeight] is the already-resolved vertical top clearance added by a badged icon
 *   (for example `resolveShellTabBadgeClearance(...).top`), or `0.dp` when unbadged.
 *
 * Negative, unspecified, or non-finite [Dp] inputs are clamped to `0.dp`, and non-finite or `< 1f`
 * [fontScale] values are clamped to `1f`.
 */
fun canWrapCompressedRailLabel(
    fitMetrics: FitRailMetrics,
    fontScale: Float = 1f,
    iconHeight: Dp = 18.dp,
    verticalPadding: Dp = 4.dp,
    lineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    badgeClearanceHeight: Dp = 0.dp,
): Boolean {
    if (fitMetrics.compressionPass <= 0 || fitMetrics.requiresScroll) return true
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val safeIcon = sanitizeShellRailBudgetDp(iconHeight)
    val safePadding = sanitizeShellRailBudgetDp(verticalPadding)
    val safeLineHeight = sanitizeShellRailBudgetDp(lineHeight)
    val safeBadgeClearance = sanitizeShellRailBudgetDp(badgeClearanceHeight)
    val twoLineTextHeight = ceil((safeLineHeight.value * 2f * safeFontScale).toDouble()).toFloat().dp
    return fitMetrics.itemHeight >= safeIcon + safeBadgeClearance + safePadding + twoLineTextHeight
}

/**
 * Solved metrics and effective top spacer padding for [AdaptiveM3NavigationRail].
 */
@Immutable
data class AdaptiveM3RailMetrics(
    val fitMetrics: FitRailMetrics,
    val appliedTopSpacerHeight: Dp,
)

/**
 * Solves [AdaptiveM3NavigationRail] metrics so [topSpacerHeight] is budgeted and applied only when
 * the rail fits without compression (`compressionPass == 0`), and reclaimed completely whenever
 * compression is needed.
 */
fun resolveAdaptiveM3RailMetrics(
    availableHeight: Dp,
    topSpacerHeight: Dp,
    itemCount: Int,
    baseItemHeight: Dp,
    baseHeaderHeight: Dp,
    baseGap: Dp,
    primaryItemMinHeight: Dp,
    minHeaderHeight: Dp,
    extraFixedHeight: Dp,
    fontScale: Float = 1f,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
): AdaptiveM3RailMetrics {
    val safeTopSpacer = sanitizeShellRailBudgetDp(topSpacerHeight)
    val fullAvailableHeight = if (availableHeight.isSpecified && availableHeight.isFinite) {
        availableHeight.coerceAtLeast(0.dp)
    } else {
        Dp.Unspecified
    }
    val uncompressedAvailableHeight = if (fullAvailableHeight.isSpecified) {
        (fullAvailableHeight - safeTopSpacer).coerceAtLeast(0.dp)
    } else {
        Dp.Unspecified
    }
    val uncompressedMetrics = computeFitRailMetrics(
        availableHeight = uncompressedAvailableHeight,
        itemCount = itemCount,
        baseItemHeight = baseItemHeight,
        baseHeaderHeight = baseHeaderHeight,
        baseGap = baseGap,
        primaryItemMinHeight = primaryItemMinHeight,
        minHeaderHeight = minHeaderHeight,
        extraFixedHeight = extraFixedHeight,
        fontScale = fontScale,
        labelLineHeight = labelLineHeight,
    )
    val useTopSpacer = safeTopSpacer > 0.dp && uncompressedMetrics.compressionPass == 0
    val resolvedMetrics = if (useTopSpacer || safeTopSpacer <= 0.dp) {
        uncompressedMetrics
    } else {
        computeFitRailMetrics(
            availableHeight = fullAvailableHeight,
            itemCount = itemCount,
            baseItemHeight = baseItemHeight,
            baseHeaderHeight = baseHeaderHeight,
            baseGap = baseGap,
            primaryItemMinHeight = primaryItemMinHeight,
            minHeaderHeight = minHeaderHeight,
            extraFixedHeight = extraFixedHeight,
            fontScale = fontScale,
            labelLineHeight = labelLineHeight,
        )
    }
    return AdaptiveM3RailMetrics(
        fitMetrics = resolvedMetrics,
        appliedTopSpacerHeight = if (useTopSpacer) safeTopSpacer else 0.dp,
    )
}

val PIPBOY_RAIL_BASE_ITEM_HEIGHT = 66.dp
private val PIPBOY_RAIL_HEADER_LABEL_HEIGHT = 28.dp
private val PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT = 168.dp
private const val PIPBOY_RAIL_TELEMETRY_LINE_COUNT = 8
private val PIPBOY_RAIL_TELEMETRY_CELL_VERTICAL_PADDING = 24.dp
private val PIPBOY_RAIL_TELEMETRY_GAUGE_BAR_HEIGHT = 4.dp
private const val PIPBOY_RAIL_TELEMETRY_SPACING_COUNT = 4

/**
 * Fixed vertical chrome budget passed from [PipBoyConsoleShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the font-scaled `PIP-OS` label, divider rules, extra
 * `Column` gaps, conditional 48dp [ShellCompactRailHeaderSection], and font-scaled
 * [PipBoyRailTelemetryBlock].
 */
@Immutable
data class PipBoyRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolvePipBoyRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dockTelemetryInRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    telemetryLineHeight: Dp = Dp.Unspecified,
    telemetrySpacing: Dp = 2.dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): PipBoyRailChromeBudget {
    val safeGap = sanitizeShellRailBudgetDp(baseGap)
    val safeDivider = sanitizeShellRailBudgetDp(dividerThickness)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val headerLabelHeight = PIPBOY_RAIL_HEADER_LABEL_HEIGHT * safeFontScale
    val telemetryFixedHeight = if (dockTelemetryInRail) {
        val safeTelemetryLineHeight = sanitizeShellRailBudgetDp(telemetryLineHeight)
        val safeTelemetrySpacing = sanitizeShellRailBudgetDp(telemetrySpacing)
        val fallbackTelemetryBlockHeight = PIPBOY_RAIL_TELEMETRY_BLOCK_HEIGHT * safeFontScale
        val telemetryBlockHeight = if (safeTelemetryLineHeight > 0.dp) {
            maxOf(
                fallbackTelemetryBlockHeight,
                safeTelemetryLineHeight * PIPBOY_RAIL_TELEMETRY_LINE_COUNT +
                    PIPBOY_RAIL_TELEMETRY_CELL_VERTICAL_PADDING +
                    PIPBOY_RAIL_TELEMETRY_GAUGE_BAR_HEIGHT +
                    safeTelemetrySpacing * PIPBOY_RAIL_TELEMETRY_SPACING_COUNT,
            )
        } else {
            fallbackTelemetryBlockHeight
        }
        telemetryBlockHeight + safeDivider + safeGap * 2
    } else {
        0.dp
    }
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        val mergedHeaderHeight = compactHeaderHeight + headerLabelHeight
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

fun shouldDockPipBoyTelemetryInRail(
    useStartRail: Boolean,
    availableRailHeight: Dp,
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    itemCount: Int = NavDestination.PRIMARY_ITEMS.size,
    primaryItemMinHeight: Dp = SHELL_FIT_RAIL_STANDARD_MIN_HEIGHT,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    telemetryLineHeight: Dp = Dp.Unspecified,
    telemetrySpacing: Dp = 2.dp,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): Boolean {
    if (!useStartRail) return false
    if (!availableRailHeight.isSpecified || !availableRailHeight.isFinite) return true
    val dockedBudget = resolvePipBoyRailChromeBudget(
        baseGap = baseGap,
        mergeHeaderIntoRail = mergeHeaderIntoRail,
        dockTelemetryInRail = true,
        dividerThickness = dividerThickness,
        fontScale = fontScale,
        telemetryLineHeight = telemetryLineHeight,
        telemetrySpacing = telemetrySpacing,
        activeSafetyPillCount = activeSafetyPillCount,
        safetyPillSpacing = safetyPillSpacing,
    )
    val metrics = computeFitRailMetrics(
        availableHeight = availableRailHeight,
        itemCount = itemCount,
        baseItemHeight = PIPBOY_RAIL_BASE_ITEM_HEIGHT,
        baseHeaderHeight = dockedBudget.baseHeaderHeight,
        baseGap = baseGap,
        primaryItemMinHeight = primaryItemMinHeight,
        minHeaderHeight = dockedBudget.minHeaderHeight,
        extraFixedHeight = dockedBudget.extraFixedHeight,
        fontScale = fontScale,
        labelLineHeight = labelLineHeight,
    )
    return !metrics.requiresScroll
}

/** Relocate telemetry when all destinations fit alone but the rail chrome cannot fit them together. */
fun shouldRelocatePipBoyRailTelemetry(
    availableHeight: Dp,
    baseGap: Dp,
    dividerThickness: Dp,
    fontScale: Float,
    labelLineHeight: Dp = SHELL_FIT_RAIL_SINGLE_LINE_TEXT_HEIGHT,
    telemetryLineHeight: Dp = Dp.Unspecified,
    telemetrySpacing: Dp = 2.dp,
): Boolean {
    fun requiresScroll(dockTelemetry: Boolean): Boolean {
        val budget = resolvePipBoyRailChromeBudget(
            baseGap = baseGap,
            mergeHeaderIntoRail = false,
            dockTelemetryInRail = dockTelemetry,
            dividerThickness = dividerThickness,
            fontScale = fontScale,
            telemetryLineHeight = telemetryLineHeight,
            telemetrySpacing = telemetrySpacing,
        )
        return computeFitRailMetrics(
            availableHeight = availableHeight,
            itemCount = NavDestination.ALL_ITEMS.size,
            baseItemHeight = PIPBOY_RAIL_BASE_ITEM_HEIGHT,
            baseHeaderHeight = budget.baseHeaderHeight,
            minHeaderHeight = budget.minHeaderHeight,
            baseGap = baseGap,
            extraFixedHeight = budget.extraFixedHeight,
            fontScale = fontScale,
            labelLineHeight = labelLineHeight,
        ).requiresScroll
    }
    return !requiresScroll(dockTelemetry = false) && requiresScroll(dockTelemetry = true)
}

private val TERMINAL_RAIL_NAV_HEADER_HEIGHT = 24.dp

/**
 * Fixed vertical chrome budget passed from [TerminalWireframeShell] to [ScrollableShellRail] so
 * [computeFitRailMetrics] accounts for the `// NAV` header label and, when compact landscape mode
 * merges the top bar into the rail, the 48dp [ShellCompactRailHeaderSection], horizontal divider,
 * and two extra `Column` gaps.
 */
@Immutable
data class TerminalRailChromeBudget(
    val baseHeaderHeight: Dp,
    val minHeaderHeight: Dp,
    val extraFixedHeight: Dp,
)

fun resolveTerminalRailChromeBudget(
    baseGap: Dp,
    mergeHeaderIntoRail: Boolean,
    dividerThickness: Dp,
    fontScale: Float = 1f,
    activeSafetyPillCount: Int = 0,
    safetyPillSpacing: Dp = SHELL_COMPACT_RAIL_HEADER_STACK_GAP,
): TerminalRailChromeBudget {
    val safeGap = baseGap.coerceAtLeast(0.dp)
    val safeDivider = dividerThickness.coerceAtLeast(0.dp)
    val safeFontScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(1f) else 1f
    val navHeaderHeight = if (safeFontScale > 1f) {
        ceil((TERMINAL_RAIL_NAV_HEADER_HEIGHT.value * safeFontScale).toDouble()).toFloat().dp
    } else {
        TERMINAL_RAIL_NAV_HEADER_HEIGHT
    }
    return if (mergeHeaderIntoRail) {
        val compactHeaderHeight = resolveCompactRailHeaderSectionHeight(
            activeSafetyPillCount = activeSafetyPillCount,
            pillSpacing = safetyPillSpacing,
        )
        val mergedHeaderHeight = navHeaderHeight + compactHeaderHeight
        TerminalRailChromeBudget(
            baseHeaderHeight = mergedHeaderHeight,
            minHeaderHeight = mergedHeaderHeight,
            extraFixedHeight = safeDivider + safeGap * 2,
        )
    } else {
        TerminalRailChromeBudget(
            baseHeaderHeight = navHeaderHeight,
            minHeaderHeight = navHeaderHeight,
            extraFixedHeight = 0.dp,
        )
    }
}
