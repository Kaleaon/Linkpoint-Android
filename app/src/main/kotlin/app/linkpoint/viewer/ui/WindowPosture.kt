package app.linkpoint.viewer.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.WindowInfoTracker
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Remembers the leading (logical start) book-pane width in dp for floating shells using
 * [LocalWindowPosture], [LocalDensity], and [LocalLayoutDirection].
 */
@Composable
internal fun rememberBookLeadingPaneWidthDp(
    viewportWidthDp: Dp?,
    posture: WindowPostureState = LocalWindowPosture.current,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
): Dp? {
    val density = LocalDensity.current
    return remember(posture, viewportWidthDp, density, layoutDirection) {
        resolveBookLeadingPaneWidthDp(
            posture = posture,
            viewportWidthDp = viewportWidthDp,
            density = density,
            layoutDirection = layoutDirection,
        )
    }
}

/**
 * Observes [WindowInfoTracker.windowLayoutInfo] for the hosting [Activity] and emits the
 * classified [WindowPostureState] without triggering activity recreation.
 */
@Composable
internal fun rememberWindowPosture(): WindowPostureState {
    val activity = LocalActivity.current
    val postureFlow =
        remember(activity) {
            if (activity != null) {
                WindowInfoTracker
                    .getOrCreate(activity)
                    .windowLayoutInfo(activity)
                    .map(::classifyWindowLayoutInfo)
                    .catch { emit(WindowPostureState.FLAT) }
            } else {
                flowOf(WindowPostureState.FLAT)
            }
        }
    val posture by postureFlow.collectAsStateWithLifecycle(initialValue = WindowPostureState.FLAT)
    return posture
}

/**
 * Computes and remembers a live [LinkpointWindowClass] from the current window container size,
 * foldable [posture], system font scale, and [largeTypeEnabled] preference.
 */
@Composable
internal fun rememberLinkpointWindowClass(
    posture: WindowPostureState = LocalWindowPosture.current,
    largeTypeEnabled: Boolean = LocalLargeTypeEnabled.current,
): LinkpointWindowClass {
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    val widthDp = with(density) { containerSize.width.toDp().value }
    val heightDp = with(density) { containerSize.height.toDp().value }
    val fontScale = currentEffectiveFontScale(largeTypeEnabled)
    return remember(widthDp, heightDp, posture, fontScale, largeTypeEnabled) {
        classifyLinkpointWindowClass(
            widthDp = widthDp,
            heightDp = heightDp,
            posture = posture,
            fontScale = fontScale,
            largeTypeEnabled = largeTypeEnabled,
        )
    }
}

/**
 * Returns `true` when a two-column component grid should collapse to a single column because
 * [containerWidth] is below [minTwoColumnWidth] or [effectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 */
internal fun shouldUseSingleColumnLayout(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minTwoColumnWidth.coerceAtLeast(0.dp) || safeScale >= collapseFontScale
}

/**
 * Resolves the column count for an adaptive multi-column component grid, collapsing to `1` when
 * [shouldUseSingleColumnLayout] is `true` or [maxColumns] is at most `1`.
 */
internal fun resolveAdaptiveColumnCount(
    containerWidth: Dp,
    effectiveFontScale: Float,
    maxColumns: Int = 2,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Int {
    if (maxColumns <= 1) return 1
    return if (
        shouldUseSingleColumnLayout(
            containerWidth = containerWidth,
            effectiveFontScale = effectiveFontScale,
            minTwoColumnWidth = minTwoColumnWidth,
            collapseFontScale = collapseFontScale,
        )
    ) {
        1
    } else {
        maxColumns
    }
}

/**
 * Returns `true` when an inline numeric/control row (such as Build Studio axis rows) has enough
 * horizontal room ([containerWidth] >= [minInlineWidth]) and text scale is below
 * [collapseFontScale] (default `1.5f`) to stay on a single horizontal line rather than stacking.
 */
internal fun shouldUseExpandedInlineRow(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minInlineWidth: Dp = COMPACT_AXIS_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth >= minInlineWidth.coerceAtLeast(0.dp) && safeScale < collapseFontScale
}

/**
 * Returns `true` when a dense multi-action toolbar header should wrap into a compact two-row
 * layout because [containerWidth] is below [minExpandedWidth] or [effectiveFontScale] exceeds
 * [collapseFontScale] (default [HEADER_COLLAPSE_FONT_SCALE_THRESHOLD]).
 */
internal fun shouldUseCompactHeaderLayout(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minExpandedWidth: Dp = EXPANDED_TOOLBAR_HEADER_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minExpandedWidth.coerceAtLeast(0.dp) || safeScale > collapseFontScale
}

/**
 * Composable wrapper around [shouldUseSingleColumnLayout] that reads [currentEffectiveFontScale].
 */
@Composable
internal fun rememberShouldUseSingleColumnLayout(
    containerWidth: Dp,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    return shouldUseSingleColumnLayout(
        containerWidth = containerWidth,
        effectiveFontScale = effectiveScale,
        minTwoColumnWidth = minTwoColumnWidth,
        collapseFontScale = collapseFontScale,
    )
}

/**
 * Composable wrapper around [shouldUseExpandedInlineRow] that reads [currentEffectiveFontScale].
 */
@Composable
internal fun rememberShouldUseExpandedInlineRow(
    containerWidth: Dp,
    minInlineWidth: Dp = COMPACT_AXIS_ROW_MIN_WIDTH,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    return shouldUseExpandedInlineRow(
        containerWidth = containerWidth,
        effectiveFontScale = effectiveScale,
        minInlineWidth = minInlineWidth,
        collapseFontScale = collapseFontScale,
    )
}

/**
 * Composable wrapper around [shouldUseCompactHeaderLayout] that reads [currentEffectiveFontScale].
 */
@Composable
internal fun rememberShouldUseCompactHeaderLayout(
    containerWidth: Dp,
    minExpandedWidth: Dp = EXPANDED_TOOLBAR_HEADER_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val effectiveScale = currentEffectiveFontScale()
    return shouldUseCompactHeaderLayout(
        containerWidth = containerWidth,
        effectiveFontScale = effectiveScale,
        minExpandedWidth = minExpandedWidth,
        collapseFontScale = collapseFontScale,
    )
}

/**
 * Returns the ambient [LocalLinkpointWindowClass] provided by [LinkpointApp], or computes a live
 * [LinkpointWindowClass] when rendered standalone (e.g. in isolated Compose tests or previews).
 */
@Composable
internal fun currentLinkpointWindowClass(): LinkpointWindowClass = LocalLinkpointWindowClass.current ?: rememberLinkpointWindowClass()

/**
 * Composable helper that checks [WindowLayoutClass.canUseInternalTwoPaneSplit] while automatically
 * suppressing nested splits when hosted inside a docked split-cockpit pane
 * ([LocalInSplitCockpitPane]).
 */
@Composable
internal fun WindowLayoutClass.canUseInternalTwoPaneSplitInPane(
    containerWidthDp: Dp,
    splitSelection: NonWorldSplitSelectionState? = LocalNonWorldSplitSelection.current,
): Boolean = canUseInternalTwoPaneSplit(
    containerWidthDp = containerWidthDp,
    splitSelection = splitSelection,
    inSplitCockpitPane = LocalInSplitCockpitPane.current,
)

internal fun resolveOfflineBuildStudioSplitMode(
    maxWidthDp: Float,
    posture: WindowPostureState,
    windowLayoutClass: WindowLayoutClass = WindowLayoutClass.DEFAULT,
    splitSelection: NonWorldSplitSelectionState? = null,
    inSplitCockpitPane: Boolean = false,
): SplitCockpitMode = when {
    inSplitCockpitPane ||
        splitSelection?.isSplitSecondaryPaneVisible == true ||
        splitSelection?.isSplitDetailPaneActive == true -> SplitCockpitMode.NONE

    posture.isTabletop -> SplitCockpitMode.TABLETOP

    posture.isBook -> SplitCockpitMode.BOOK

    windowLayoutClass.canUseInternalTwoPaneSplit(
        containerWidthDp = maxWidthDp.dp,
        splitSelection = splitSelection,
        inSplitCockpitPane = inSplitCockpitPane,
    ) -> SplitCockpitMode.WIDE_HORIZONTAL

    else -> SplitCockpitMode.NONE
}
