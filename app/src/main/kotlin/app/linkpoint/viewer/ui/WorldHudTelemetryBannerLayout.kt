package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Returns true when Top Essentials is hidden and row-one horizontal space beside Top-End controls
 * (such as [WorldHudRestoreControls] + [WorldZenToggleButton]) is narrower than
 * [HUD_PERF_OVERLAY_MIN_WIDTH], requiring `PERF_LAG` to shift below row one.
 */
internal fun shouldOffsetPerfLagBelowTopEnd(
    showTopEssentialsBar: Boolean,
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
): Boolean {
    if (showTopEssentialsBar) return false
    val rowOneWidth = viewportWidthDp - startPadding - topStartEndPadding
    return rowOneWidth < HUD_PERF_OVERLAY_MIN_WIDTH
}

/**
 * Computes the vertical top offset for the `PERF_LAG` cluster. Offsets below Top-End controls
 * when [showTopEssentialsBar] is false and row-one width < [HUD_PERF_OVERLAY_MIN_WIDTH], or below
 * the active top-center stack with [verticalGutter] when [clearTopCenterStack] is true.
 */
internal fun computePerfLagTopOffsetDp(
    showTopEssentialsBar: Boolean,
    measuredTopEssentialsHeightDp: Dp,
    measuredTopEndHeightDp: Dp,
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
    extraHudPadTop: Dp = 0.dp,
    rowGap: Dp = 6.dp,
    clearTopCenterStack: Boolean = false,
    hudTopClearanceDp: Dp = 0.dp,
    bannerActive: Boolean = false,
    measuredBannerHeightDp: Dp = 0.dp,
    hopItineraryActive: Boolean = false,
    measuredHopItineraryHeightDp: Dp = 0.dp,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
    minHopItineraryHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): Dp {
    val baseTopOffset = when {
        showTopEssentialsBar -> {
            val topEssentialsBottomDp = if (measuredTopEssentialsHeightDp > 0.dp) measuredTopEssentialsHeightDp else 56.dp + extraHudPadTop
            topEssentialsBottomDp + rowGap
        }

        shouldOffsetPerfLagBelowTopEnd(false, viewportWidthDp, topStartEndPadding, startPadding) -> {
            maxOf(measuredTopEndHeightDp, HUD_MIN_TOP_BAR_HEIGHT + extraHudPadTop) + rowGap
        }

        else -> 2.dp + extraHudPadTop + rowGap
    }
    if (!clearTopCenterStack || (!bannerActive && !hopItineraryActive)) return baseTopOffset
    val effectiveHudTopClearance = if (hudTopClearanceDp > 0.dp) {
        hudTopClearanceDp
    } else {
        computeHudTopClearance(
            measuredTopHudHeight = maxOf(measuredTopEssentialsHeightDp, measuredTopEndHeightDp),
            gutter = verticalGutter,
            minTopBarHeight = HUD_MIN_TOP_BAR_HEIGHT + extraHudPadTop,
        )
    }
    var topCenterBottomWithGutter = computeHopItineraryTopClearance(
        hudTopClearance = effectiveHudTopClearance,
        bannerActive = bannerActive,
        measuredBannerHeight = measuredBannerHeightDp,
        gutter = verticalGutter,
        minBannerHeight = minBannerHeight,
    )
    if (hopItineraryActive) {
        topCenterBottomWithGutter += maxOf(measuredHopItineraryHeightDp, minHopItineraryHeight) + verticalGutter
    }
    return maxOf(baseTopOffset, topCenterBottomWithGutter)
}

/** Resolved horizontal width cap, leading/trailing padding, and leading-clearance flag for [WorldTopCenterBannerSlot]. */
internal data class TopBannerSlotLayout(
    val maxWidthDp: Dp,
    val endPaddingDp: Dp,
    val startPaddingDp: Dp = 12.dp,
    val leadingClearedHorizontally: Boolean = false,
)

/**
 * Computes horizontal clear-span layout (`maxWidthDp`, `startPaddingDp`, `endPaddingDp`) for
 * Top-Center banners between leading default-slot `PERF_LAG` and trailing minimap/drawer on wide
 * viewports (`>= 600.dp`). Drops leading occlusion first if clear span < [HUD_TOP_BANNER_MIN_CLEAR_SPAN].
 */
internal fun computeTopBannerSlotLayout(
    viewportWidthDp: Dp,
    minimapVisible: Boolean,
    minimapWidthDp: Dp,
    edgeMargin: Dp = 12.dp,
    minimapEndPadding: Dp = 10.dp,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    trailingOcclusionWidthDp: Dp = 0.dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
    leadingOcclusionWidthDp: Dp = 0.dp,
): TopBannerSlotLayout {
    val effectiveWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        minOf(viewportWidthDp, safePaneWidthDp)
    } else {
        viewportWidthDp
    }
    val defaultMax = (effectiveWidthDp - edgeMargin * 2).coerceIn(0.dp, 460.dp)
    if (effectiveWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH) {
        return TopBannerSlotLayout(maxWidthDp = defaultMax, endPaddingDp = edgeMargin, startPaddingDp = edgeMargin)
    }
    val minimapOcclusion = if (minimapVisible) minimapEndPadding + minimapWidthDp + gutter else 0.dp
    val effectiveTrailingOcclusion = maxOf(minimapOcclusion, trailingOcclusionWidthDp.coerceAtLeast(0.dp))
    val effectiveLeadingOcclusion = leadingOcclusionWidthDp.coerceAtLeast(0.dp)
    if (effectiveTrailingOcclusion <= 0.dp && effectiveLeadingOcclusion <= 0.dp) {
        return TopBannerSlotLayout(maxWidthDp = defaultMax, endPaddingDp = edgeMargin, startPaddingDp = edgeMargin)
    }
    val candidateStartPadding = maxOf(edgeMargin, effectiveLeadingOcclusion)
    val candidateEndPadding = maxOf(edgeMargin, effectiveTrailingOcclusion)
    val clearSpanWithBoth = (effectiveWidthDp - candidateStartPadding - candidateEndPadding).coerceAtLeast(0.dp)
    if (clearSpanWithBoth >= HUD_TOP_BANNER_MIN_CLEAR_SPAN) {
        return TopBannerSlotLayout(
            maxWidthDp = minOf(defaultMax, clearSpanWithBoth),
            endPaddingDp = candidateEndPadding,
            startPaddingDp = candidateStartPadding,
            leadingClearedHorizontally = effectiveLeadingOcclusion > 0.dp,
        )
    }
    if (effectiveLeadingOcclusion > 0.dp && effectiveTrailingOcclusion > 0.dp) {
        val clearSpanTrailingOnly = (effectiveWidthDp - edgeMargin - candidateEndPadding).coerceAtLeast(0.dp)
        if (clearSpanTrailingOnly >= HUD_TOP_BANNER_MIN_CLEAR_SPAN) {
            return TopBannerSlotLayout(
                maxWidthDp = minOf(defaultMax, clearSpanTrailingOnly),
                endPaddingDp = candidateEndPadding,
                startPaddingDp = edgeMargin,
            )
        }
    }
    return TopBannerSlotLayout(maxWidthDp = defaultMax, endPaddingDp = edgeMargin, startPaddingDp = edgeMargin)
}

internal fun solveDefaultHopItineraryBounds(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    hudTopClearance: Float,
    extraHorizontalInset: Float,
    trailingOcclusionWidthDp: Float,
    bannerActive: Boolean,
    bannerHeightDp: Float,
    bannerLayout: TopBannerSlotLayout,
    hopItineraryScale: Float,
    hopItineraryWidthDp: Float?,
    hopItineraryHeightDp: Float,
): HudRect {
    val hopTop = computeHopItineraryTopClearance(
        hudTopClearance = hudTopClearance.dp,
        bannerActive = bannerActive,
        measuredBannerHeight = if (bannerActive) bannerHeightDp.dp else 0.dp,
    ).value
    val hopBaseStart = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + extraHorizontalInset
    val hopStart = maxOf(hopBaseStart, bannerLayout.startPaddingDp.value)
    val hopEnd = maxOf(hopBaseStart, bannerLayout.endPaddingDp.value, trailingOcclusionWidthDp)
    val hopClearSpan = (viewportWidthDp - hopStart - hopEnd).coerceAtLeast(0f)
    val hopMaxWidth = computeHopItineraryPillMaxWidth(
        maxWidth = bannerLayout.maxWidthDp,
        scale = hopItineraryScale,
    ).value
    val hopWidth = (hopItineraryWidthDp ?: hopMaxWidth).coerceIn(0f, minOf(hopClearSpan, hopMaxWidth))
    val hopLeft = hopStart + ((hopClearSpan - hopWidth).coerceAtLeast(0f) * 0.5f)
    val hopHeight = hopItineraryHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
    return HudRect(
        left = hopLeft,
        top = hopTop,
        right = (hopLeft + hopWidth).coerceAtMost(viewportWidthDp),
        bottom = (hopTop + hopHeight).coerceAtMost(viewportHeightDp),
    )
}

internal fun solveDefaultPerfLagBounds(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    zenMode: Boolean,
    measuredTopHudHeight: Dp,
    topEndBottomDp: Float,
    topStartEndPadding: Float,
    perfLagStartPad: Float,
    perfLagAvailableWidth: Float,
    extraTop: Float,
    hudTopClearance: Float,
    bannerActive: Boolean,
    bannerHeightDp: Float,
    bannerLayout: TopBannerSlotLayout,
    hopItineraryActive: Boolean,
    hopItineraryHeightDp: Float,
    resolvedBottomReserved: Float,
    perfLagHeightDp: Float?,
): HudRect {
    val perfLagTop = computePerfLagTopOffsetDp(
        showTopEssentialsBar = !zenMode,
        measuredTopEssentialsHeightDp = measuredTopHudHeight,
        measuredTopEndHeightDp = topEndBottomDp.dp,
        viewportWidthDp = viewportWidthDp.dp,
        topStartEndPadding = topStartEndPadding.dp,
        startPadding = perfLagStartPad.dp,
        extraHudPadTop = extraTop.dp,
        clearTopCenterStack = !bannerLayout.leadingClearedHorizontally,
        hudTopClearanceDp = hudTopClearance.dp,
        bannerActive = bannerActive,
        measuredBannerHeightDp = if (bannerActive) bannerHeightDp.dp else 0.dp,
        hopItineraryActive = hopItineraryActive,
        measuredHopItineraryHeightDp = if (hopItineraryActive) hopItineraryHeightDp.dp else 0.dp,
    ).value
    val maxPerfHeight = computePerfOverlayMaxHeightDp(
        viewportHeightDp = viewportHeightDp.dp,
        topOffsetDp = perfLagTop.dp,
        bottomClearanceDp = resolvedBottomReserved.dp,
    ).value
    val resolvedPerfHeight = (perfLagHeightDp ?: maxPerfHeight).coerceIn(HUD_MIN_TOUCH_TARGET.value, maxPerfHeight)
    return HudRect(
        left = perfLagStartPad,
        top = perfLagTop,
        right = (perfLagStartPad + perfLagAvailableWidth).coerceAtMost(viewportWidthDp),
        bottom = (perfLagTop + resolvedPerfHeight).coerceAtMost(viewportHeightDp),
    )
}
