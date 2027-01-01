package app.linkpoint.viewer.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LookResolver
import kotlin.math.roundToInt

val ADAPTIVE_NAV_OVERFLOW_EDGE_FADE_WIDTH: Dp = 12.dp

class AdaptiveCompactNavBarInitialScrollSnapState(
    private val layoutDirection: LayoutDirection,
    private val startPaddingPx: Int,
    private val endPaddingPx: Int,
    val hasCompletedInitialScrollSnap: Boolean,
    private val onSelectedBoundsChanged: (IntRange) -> Unit,
) {
    fun Modifier.trackSelected(isSelected: Boolean): Modifier = if (isSelected) {
        onPlaced { coordinates ->
            onSelectedBoundsChanged(
                computeAdaptiveNavSelectedBoundsPx(
                    coordinates = coordinates,
                    layoutDirection = layoutDirection,
                    startPaddingPx = startPaddingPx,
                    endPaddingPx = endPaddingPx,
                ),
            )
        }
    } else {
        this
    }
}

@Composable
fun rememberAdaptiveCompactNavBarInitialScrollSnap(
    isScrollable: Boolean,
    contentPadding: PaddingValues,
    scrollState: ScrollState,
): AdaptiveCompactNavBarInitialScrollSnapState {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val startPaddingPx = with(density) { contentPadding.calculateStartPadding(layoutDirection).roundToPx() }
    val endPaddingPx = with(density) { contentPadding.calculateEndPadding(layoutDirection).roundToPx() }
    var selectedBoundsPx by remember { mutableStateOf<IntRange?>(null) }
    var hasCompletedInitialScrollSnap by remember { mutableStateOf(false) }
    LaunchedEffect(isScrollable) {
        if (!isScrollable) {
            hasCompletedInitialScrollSnap = false
            selectedBoundsPx = null
        }
    }
    AdaptiveCompactNavBarInitialScrollSnapEffect(
        isScrollable = isScrollable,
        hasCompletedInitialScrollSnap = hasCompletedInitialScrollSnap,
        selectedBoundsPx = selectedBoundsPx,
        scrollState = scrollState,
        onSnapComplete = { hasCompletedInitialScrollSnap = true },
    )
    return AdaptiveCompactNavBarInitialScrollSnapState(
        layoutDirection = layoutDirection,
        startPaddingPx = startPaddingPx,
        endPaddingPx = endPaddingPx,
        hasCompletedInitialScrollSnap = hasCompletedInitialScrollSnap,
        onSelectedBoundsChanged = { selectedBoundsPx = it },
    )
}

private fun computeAdaptiveNavSelectedBoundsPx(
    coordinates: LayoutCoordinates,
    layoutDirection: LayoutDirection,
    startPaddingPx: Int,
    endPaddingPx: Int,
): IntRange {
    val parentWidth = coordinates.parentLayoutCoordinates?.size?.width ?: 0
    val posX = coordinates.positionInParent().x
    val itemWidth = coordinates.size.width
    val itemStartFromStartEdge = if (layoutDirection == LayoutDirection.Rtl && parentWidth > 0) {
        (parentWidth - (posX + itemWidth)).roundToInt()
    } else {
        posX.roundToInt()
    }
    val boundsStart = itemStartFromStartEdge.coerceAtLeast(0)
    val boundsEnd = (startPaddingPx + itemStartFromStartEdge + itemWidth + endPaddingPx).coerceAtLeast(boundsStart)
    return boundsStart..boundsEnd
}

@Composable
private fun AdaptiveCompactNavBarInitialScrollSnapEffect(
    isScrollable: Boolean,
    hasCompletedInitialScrollSnap: Boolean,
    selectedBoundsPx: IntRange?,
    scrollState: ScrollState,
    onSnapComplete: () -> Unit,
) {
    val observedScrollValue = if (hasCompletedInitialScrollSnap) 0 else scrollState.value
    LaunchedEffect(
        isScrollable,
        hasCompletedInitialScrollSnap,
        selectedBoundsPx,
        scrollState.viewportSize,
        scrollState.maxValue,
        observedScrollValue,
    ) {
        if (!isScrollable || hasCompletedInitialScrollSnap) return@LaunchedEffect
        val bounds = selectedBoundsPx ?: return@LaunchedEffect
        val viewport = scrollState.viewportSize
        if (viewport <= 0) return@LaunchedEffect
        val maxScroll = scrollState.maxValue
        val current = scrollState.value
        val target = when {
            bounds.last - bounds.first >= viewport -> bounds.first.coerceIn(0, maxScroll)
            bounds.first < current -> bounds.first.coerceIn(0, maxScroll)
            bounds.last > current + viewport -> (bounds.last - viewport).coerceIn(0, maxScroll)
            else -> current
        }
        if (target != current) {
            val _ = scrollState.scrollTo(target)
        } else {
            onSnapComplete()
        }
    }
}

fun Modifier.adaptiveNavBarEdgeFadeMaskModifier(
    useEdgeFadeMask: Boolean,
    showStart: Boolean,
    showEnd: Boolean,
    maskColor: Color,
    fadeWidth: Dp,
): Modifier {
    if (!useEdgeFadeMask || (!showStart && !showEnd)) return this
    val maskOpaqueColor = maskColor.copy(alpha = 1f)
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val fadeWidthPx = fadeWidth.toPx().coerceAtMost(size.width * 0.45f)
            if (fadeWidthPx > 0f) {
                val isRtl = layoutDirection == LayoutDirection.Rtl
                val fadeLeft = if (isRtl) showEnd else showStart
                val fadeRight = if (isRtl) showStart else showEnd
                if (fadeLeft) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, maskOpaqueColor),
                            startX = 0f,
                            endX = fadeWidthPx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(fadeWidthPx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeRight) {
                    val rightStartX = (size.width - fadeWidthPx).coerceAtLeast(0f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(maskOpaqueColor, Color.Transparent),
                            startX = rightStartX,
                            endX = size.width,
                        ),
                        topLeft = Offset(rightStartX, 0f),
                        size = Size(size.width - rightStartX, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
        }
}

/**
 * Computes the available horizontal text width budget (in [Dp]) for each equal-weight compact
 * navigation tab slot after deducting outer bar padding, any leading Start control width,
 * inter-item spacing, per-tab horizontal padding, and any inline per-tab icon or badge widths.
 */
fun computeCompactNavBarSlotTextBudgetDp(
    availableWidthDp: Dp,
    itemCount: Int,
    barHorizontalPadding: Dp,
    interTabSpacing: Dp,
    tabHorizontalPadding: Dp,
    leadingReservedWidthDp: Dp = 0.dp,
    inlineIconReservedWidthDp: Dp = 0.dp,
    inlineBadgeReservedWidthDp: Dp = 0.dp,
    trailingReservedWidthDp: Dp = 0.dp,
): Dp {
    if (itemCount <= 0 || availableWidthDp <= 0.dp) return 0.dp
    val reservedLeadingDp = leadingReservedWidthDp.coerceAtLeast(0.dp)
    val reservedTrailingDp = trailingReservedWidthDp.coerceAtLeast(0.dp)
    val interItemGapCount = (itemCount - 1) +
        (if (reservedLeadingDp > 0.dp) 1 else 0) +
        (if (reservedTrailingDp > 0.dp) 1 else 0)
    val slotWidthDp = (
        availableWidthDp -
            barHorizontalPadding * 2 -
            reservedLeadingDp -
            reservedTrailingDp -
            interTabSpacing * interItemGapCount
        ) / itemCount
    val reservedInlineDp = inlineIconReservedWidthDp.coerceAtLeast(0.dp) +
        inlineBadgeReservedWidthDp.coerceAtLeast(0.dp)
    return (slotWidthDp - tabHorizontalPadding * 2 - reservedInlineDp).coerceAtLeast(0.dp)
}

fun <T> extractCompactNavDestinations(items: List<T>): List<NavDestination> = if (items.isNotEmpty() && items.all { it is NavDestination }) {
    items.filterIsInstance<NavDestination>()
} else {
    emptyList()
}

fun PaddingValues.averageHorizontalPadding(layoutDirection: LayoutDirection): Dp = (calculateStartPadding(layoutDirection) + calculateEndPadding(layoutDirection)) / 2f

/**
 * Returns `true` only after [ScrollState.maxValue] has been measured to a finite positive overflow
 * range (`1 until Int.MAX_VALUE`), ensuring frame 1 measures at full width and bars whose tabs fit
 * without gutters never trigger false overflow.
 */
fun hasMeasuredAdaptiveNavBarOverflow(
    isScrollable: Boolean,
    maxScrollValue: Int,
): Boolean = isScrollable && maxScrollValue in 1 until Int.MAX_VALUE

/**
 * Resolves the inner scroll row [PaddingValues] for [AdaptiveCompactNavBar].
 *
 * When [hasMeasuredOverflow] is `true`, symmetric outer overflow gutter slots already reserve
 * [overflowChevronInset] on both edges, so that inset is deducted from horizontal [contentPadding]
 * (clamped at `0.dp`) to prevent double-insetting capsule endcaps at scroll limits while preserving
 * vertical padding. When overflow is inactive or [overflowChevronInset] is `0.dp`, the original
 * [contentPadding] is returned unchanged.
 */
fun resolveAdaptiveNavBarScrollContentPadding(
    contentPadding: PaddingValues,
    layoutDirection: LayoutDirection,
    hasMeasuredOverflow: Boolean,
    overflowChevronInset: Dp,
): PaddingValues {
    val resolvedChevronInset = overflowChevronInset.coerceAtLeast(0.dp)
    if (!hasMeasuredOverflow || resolvedChevronInset == 0.dp) {
        return contentPadding
    }
    val start = (contentPadding.calculateStartPadding(layoutDirection) - resolvedChevronInset).coerceAtLeast(0.dp)
    val end = (contentPadding.calculateEndPadding(layoutDirection) - resolvedChevronInset).coerceAtLeast(0.dp)
    return PaddingValues(
        start = start,
        top = contentPadding.calculateTopPadding(),
        end = end,
        bottom = contentPadding.calculateBottomPadding(),
    )
}

fun resolveAdaptiveCompactNavBarScrollable(
    forceScroll: Boolean,
    forceNonScroll: Boolean,
    preferNonScrollWhenLabelsFit: Boolean,
    thresholdScroll: Boolean,
    needsOverflowScroll: Boolean,
): Boolean = when {
    forceScroll -> true
    forceNonScroll -> false
    preferNonScrollWhenLabelsFit -> needsOverflowScroll
    else -> thresholdScroll || needsOverflowScroll
}

fun shouldPreferNonScrollFloatingDock(
    bookDockWidthDp: Dp?,
    dockAvailableWidthDp: Dp,
    contentPadding: PaddingValues,
    layoutDirection: LayoutDirection,
    interTabSpacing: Dp,
    itemCount: Int,
    minTouchTarget: Dp,
): Boolean {
    if (bookDockWidthDp != null) return false
    val resolvedItemCount = itemCount.coerceAtLeast(1)
    val barHorizontalPadding = contentPadding.calculateStartPadding(layoutDirection) +
        contentPadding.calculateEndPadding(layoutDirection)
    val equalSlotWidthDp = (
        dockAvailableWidthDp - barHorizontalPadding - interTabSpacing * (resolvedItemCount - 1)
        ) / resolvedItemCount
    return equalSlotWidthDp >= minTouchTarget
}

/**
 * Computes the radius-aware horizontal endcap padding and overflow chevron inset for a floating
 * `999.dp` capsule bottom dock so outer tabs, focus rings, and overflow chevrons clear the
 * semicircular endcaps across all density tiers and font scales.
 */
fun resolveFloatingCapsuleDockHorizontalInset(
    dockBarHeight: Dp,
    tabVerticalPadding: Dp,
    dockVerticalPadding: Dp,
    labelLineHeight: Dp,
    minHorizontalPadding: Dp,
    measuredDockHeight: Dp = 0.dp,
    iconSize: Dp = 18.dp,
    iconLabelSpacing: Dp = 0.dp,
    minTabHeight: Dp = 48.dp,
): Dp {
    val effectiveTabHeight = maxOf(
        minTabHeight,
        iconSize + iconLabelSpacing + labelLineHeight + tabVerticalPadding * 2,
    )
    val effectiveBarHeight = maxOf(
        dockBarHeight,
        measuredDockHeight,
        effectiveTabHeight + dockVerticalPadding * 2,
    )
    return maxOf(
        minHorizontalPadding,
        LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = effectiveBarHeight,
            verticalPadding = dockVerticalPadding,
        ),
    )
}

/**
 * Composable wrapper around [resolveFloatingCapsuleDockHorizontalInset] that resolves
 * [labelStyle]'s scaled line height using [LocalDensity].
 */
@Composable
fun rememberFloatingCapsuleDockHorizontalInset(
    dockBarHeight: Dp,
    tabVerticalPadding: Dp,
    dockVerticalPadding: Dp,
    minHorizontalPadding: Dp,
    labelStyle: TextStyle = MaterialTheme.typography.labelSmall,
    measuredDockHeight: Dp = 0.dp,
    iconSize: Dp = 18.dp,
    iconLabelSpacing: Dp = 0.dp,
    minTabHeight: Dp = 48.dp,
): Dp {
    val density = LocalDensity.current
    val labelLineHeight = with(density) {
        (if (labelStyle.lineHeight.isSpecified) labelStyle.lineHeight else labelStyle.fontSize).toDp()
    }
    return resolveFloatingCapsuleDockHorizontalInset(
        dockBarHeight = dockBarHeight,
        tabVerticalPadding = tabVerticalPadding,
        dockVerticalPadding = dockVerticalPadding,
        labelLineHeight = labelLineHeight,
        minHorizontalPadding = minHorizontalPadding,
        measuredDockHeight = measuredDockHeight,
        iconSize = iconSize,
        iconLabelSpacing = iconLabelSpacing,
        minTabHeight = minTabHeight,
    )
}

@Composable
fun shouldPreferNonScrollMicroFloatingDock(
    bookDockWidthDp: Dp?,
    dockAvailableWidthDp: Dp,
    itemCount: Int,
    horizontalContentPadding: Dp = LocalLinkpointDensity.current.microSpacing,
): Boolean {
    val densityTokens = LocalLinkpointDensity.current
    return shouldPreferNonScrollFloatingDock(
        bookDockWidthDp = bookDockWidthDp,
        dockAvailableWidthDp = dockAvailableWidthDp,
        contentPadding = PaddingValues(
            horizontal = horizontalContentPadding,
            vertical = densityTokens.microSpacing,
        ),
        layoutDirection = LocalLayoutDirection.current,
        interTabSpacing = densityTokens.microArrangement.spacing,
        itemCount = itemCount,
        minTouchTarget = densityTokens.minTouchTarget,
    )
}
