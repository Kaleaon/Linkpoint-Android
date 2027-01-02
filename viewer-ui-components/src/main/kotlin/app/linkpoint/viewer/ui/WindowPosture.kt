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

val NARROW_CARD_STACK_MIN_WIDTH: Dp = 280.dp
val COMPACT_ACTION_ROW_STACK_MIN_WIDTH: Dp = 300.dp
val COMPACT_ROSTER_ROW_MIN_WIDTH: Dp = 280.dp
val COMPACT_MODERATION_ROSTER_ROW_MIN_WIDTH: Dp = 360.dp
val SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH: Dp = 400.dp
val COMPACT_STRIP_MAX_WIDTH: Dp = 360.dp
val WIDE_DIAGRAM_MIN_WIDTH: Dp = 520.dp
val LOGIN_TOP_BAR_WRAP_MIN_WIDTH: Dp = 480.dp
val WIDE_MESH_UPLOAD_SPLIT_MIN_WIDTH: Dp = 820.dp
val MAP_ZOOM_VERTICAL_MAX_WIDTH: Dp = 224.dp
val MAP_ZOOM_HORIZONTAL_MAX_WIDTH: Dp = 300.dp
val PLANET_UPPER_DOCK_TWO_ROW_MAX_WIDTH: Dp = 400.dp
val COMPACT_WORLD_OVERLAY_MIN_WIDTH: Dp = 340.dp
val COMPACT_WORLD_OVERLAY_MIN_HEIGHT: Dp = 420.dp
val COMPACT_ALT_MONITOR_FEED_MIN_HEIGHT: Dp = 380.dp
val COMPACT_INSPECTOR_CALLOUT_ROW_MIN_HEIGHT: Dp = 120.dp
val COMPACT_FOOTER_FOLD_MIN_HEIGHT: Dp = 420.dp
val COMPACT_SEARCH_HEADER_FOLD_MIN_HEIGHT: Dp = 480.dp
val COMPACT_DEBUG_FILTER_STACK_MIN_WIDTH: Dp = 400.dp
val TEXTURE_CONSOLE_SEARCH_STACK_MIN_WIDTH: Dp = 400.dp
val COMPACT_DEBUG_ROW_VALUE_STACK_MIN_WIDTH: Dp = 360.dp
val COMPACT_LOCAL_TRANSCRIPT_HEADER_FOLD_MIN_HEIGHT: Dp = 280.dp
val COMPACT_GROUP_DETAIL_BOTTOM_ACTIONS_FOLD_MIN_HEIGHT: Dp = 280.dp
val COMPACT_DESTINATIONS_SCROLL_MIN_HEIGHT: Dp = 460.dp
val COMPACT_SCRIPT_EDITOR_BODY_SCROLL_MIN_HEIGHT: Dp = 280.dp
val COMPACT_SCRIPT_CONSOLE_UNIFIED_SCROLL_MIN_HEIGHT: Dp = 600.dp
val COMPACT_MAP_SEARCH_HUD_SIDE_BY_SIDE_MAX_HEIGHT: Dp = 220.dp
val COMPACT_MAP_SEARCH_HUD_MIN_WIDTH: Dp = 340.dp
val COMPACT_DISCONNECT_LIST_MIN_HEIGHT: Dp = 360.dp
val COMPACT_HUD_OVERLAY_MAX_HEIGHT_BUDGET: Dp = 140.dp
val COMPACT_DPAD_TOOLBAR_MIN_HEIGHT: Dp = 400.dp
val ADAPTIVE_THREE_COLUMN_METRIC_MIN_WIDTH: Dp = 360.dp
val ADAPTIVE_TWO_COLUMN_METRIC_MIN_WIDTH: Dp = 240.dp
const val ADAPTIVE_TWO_COLUMN_METRIC_COLLAPSE_FONT_SCALE: Float = 1.6f

/**
 * Remembers the leading (logical start) book-pane width in dp for floating shells using
 * [LocalWindowPosture], [LocalDensity], [LocalLayoutDirection], and [LocalBookSplitCollapsed].
 */
@Composable
fun rememberBookLeadingPaneWidthDp(
    viewportWidthDp: Dp?,
    posture: WindowPostureState = LocalWindowPosture.current,
    layoutDirection: LayoutDirection = LocalLayoutDirection.current,
    isBookSplitCollapsed: Boolean = LocalBookSplitCollapsed.current,
): Dp? {
    val density = LocalDensity.current
    return remember(posture, viewportWidthDp, density, layoutDirection, isBookSplitCollapsed) {
        resolveBookLeadingPaneWidthDp(
            posture = posture,
            viewportWidthDp = viewportWidthDp,
            density = density,
            layoutDirection = layoutDirection,
            isBookSplitCollapsed = isBookSplitCollapsed,
        )
    }
}

/**
 * Observes [WindowInfoTracker.windowLayoutInfo] for the hosting [Activity] and emits the
 * classified [WindowPostureState] without triggering activity recreation.
 */
@Composable
fun rememberWindowPosture(): WindowPostureState {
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
fun rememberLinkpointWindowClass(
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
fun shouldUseSingleColumnLayout(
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
fun resolveAdaptiveColumnCount(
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
 * Resolves a 1-, 2-, or 3-column count for adaptive compact metric grids based on
 * [containerWidth] and [effectiveFontScale]:
 * - `3` columns when [containerWidth] >= [minThreeColumnWidth] (default `360.dp`) and
 *   [effectiveFontScale] < [threeColumnCollapseFontScale] (default `1.3f`).
 * - `2` columns when [containerWidth] >= [minTwoColumnWidth] (default `240.dp`) and
 *   [effectiveFontScale] < [twoColumnCollapseFontScale] (default `1.6f`).
 * - `1` column otherwise.
 */
fun resolveAdaptiveMetricColumnCount(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minThreeColumnWidth: Dp = ADAPTIVE_THREE_COLUMN_METRIC_MIN_WIDTH,
    minTwoColumnWidth: Dp = ADAPTIVE_TWO_COLUMN_METRIC_MIN_WIDTH,
    threeColumnCollapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
    twoColumnCollapseFontScale: Float = ADAPTIVE_TWO_COLUMN_METRIC_COLLAPSE_FONT_SCALE,
): Int {
    val safeWidth = if (containerWidth.value.isFinite()) containerWidth.coerceAtLeast(0.dp) else 0.dp
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    val safeThreeWidth = minThreeColumnWidth.coerceAtLeast(0.dp)
    val safeTwoWidth = minTwoColumnWidth.coerceAtLeast(0.dp)
    return when {
        safeWidth >= safeThreeWidth && safeScale < threeColumnCollapseFontScale -> 3
        safeWidth >= safeTwoWidth && safeScale < twoColumnCollapseFontScale -> 2
        else -> 1
    }
}

/**
 * Returns `true` when an inline numeric/control row (such as Build Studio axis rows) has enough
 * horizontal room ([containerWidth] >= [minInlineWidth]) and text scale is below
 * [collapseFontScale] (default `1.5f`) to stay on a single horizontal line rather than stacking.
 */
fun shouldUseExpandedInlineRow(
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
fun shouldUseCompactHeaderLayout(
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
fun rememberShouldUseSingleColumnLayout(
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
fun rememberShouldUseExpandedInlineRow(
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
fun rememberShouldUseCompactHeaderLayout(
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
fun currentLinkpointWindowClass(): LinkpointWindowClass = LocalLinkpointWindowClass.current ?: rememberLinkpointWindowClass()

/**
 * Composable helper that checks [WindowLayoutClass.canUseInternalTwoPaneSplit] while automatically
 * suppressing nested splits when hosted inside a docked split-cockpit pane
 * ([LocalInSplitCockpitPane]).
 */
@Composable
fun WindowLayoutClass.canUseInternalTwoPaneSplitInPane(
    containerWidthDp: Dp,
    splitSelection: NonWorldSplitSelectionState? = LocalNonWorldSplitSelection.current,
): Boolean = canUseInternalTwoPaneSplit(
    containerWidthDp = containerWidthDp,
    splitSelection = splitSelection,
    inSplitCockpitPane = LocalInSplitCockpitPane.current,
)

fun resolveOfflineBuildStudioSplitMode(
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

/**
 * Returns `true` when card action buttons should stack full-width instead of pairing two actions
 * on the first row, because [containerWidth] is below [minPairWidth] or [effectiveFontScale]
 * reaches [collapseFontScale].
 */
fun shouldStackCardActionRows(
    containerWidth: Dp,
    effectiveFontScale: Float,
    minPairWidth: Dp = COMPACT_ACTION_ROW_STACK_MIN_WIDTH,
    collapseFontScale: Float = HEADER_COLLAPSE_FONT_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeWidth < minPairWidth.coerceAtLeast(0.dp) || safeScale >= collapseFontScale
}

/**
 * Returns `true` when inline roster row actions should stack below member metadata because
 * [containerWidth] is narrower than the row threshold or [effectiveFontScale] reaches
 * [collapseFontScale] (default `1.5f`).
 */
fun shouldStackCompactRosterActions(
    containerWidth: Dp,
    canModerate: Boolean,
    effectiveFontScale: Float = 1.0f,
    collapseFontScale: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): Boolean {
    val safeWidth = containerWidth.coerceAtLeast(0.dp)
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    val minWidth = if (canModerate) COMPACT_MODERATION_ROSTER_ROW_MIN_WIDTH else COMPACT_ROSTER_ROW_MIN_WIDTH
    return safeWidth < minWidth || safeScale >= collapseFontScale
}

/**
 * Returns `true` when a compact horizontal readout strip (such as the Classic Winamp EQ strip)
 * should tighten its bar count and padding for narrow widths (`<= 360.dp`).
 */
fun shouldUseCompactStripLayout(containerWidth: Dp): Boolean = containerWidth <= COMPACT_STRIP_MAX_WIDTH

/**
 * Returns `true` when a wide diagram container has enough width (`>= 520.dp`) and is not in a
 * compact-height window.
 */
fun WindowLayoutClass.supportsWideDiagramForContainer(containerWidth: Dp): Boolean = !isCompactHeight && containerWidth >= WIDE_DIAGRAM_MIN_WIDTH

/**
 * Returns `true` when a stacked destination message layout should activate due to explicit
 * stacking or narrow width (`< 300.dp`).
 */
fun shouldUseStackedDestinationCard(
    containerWidth: Dp,
    stackMessageBelow: Boolean,
): Boolean = stackMessageBelow || containerWidth < COMPACT_ACTION_ROW_STACK_MIN_WIDTH

/**
 * Returns `true` when the login top bar should wrap onto multiple rows for large text or
 * narrow container width (`< 480.dp`). Five chips need ~480dp single-row; below that the
 * weighted appearance chip collapses under the 48dp touch minimum.
 */
fun shouldWrapLoginTopBar(
    containerWidth: Dp,
    effectiveFontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= HEADER_COLLAPSE_FONT_SCALE_THRESHOLD || containerWidth < LOGIN_TOP_BAR_WRAP_MIN_WIDTH
}

/**
 * Returns `true` when the Mesh Upload dialog can open its wide two-pane layout (`>= 820.dp`).
 */
@Composable
fun WindowLayoutClass.canUseWideMeshUploadSplitInPane(
    containerWidth: Dp,
    splitSelection: NonWorldSplitSelectionState? = LocalNonWorldSplitSelection.current,
): Boolean = canUseInternalTwoPaneSplitInPane(containerWidth, splitSelection) &&
    containerWidth >= WIDE_MESH_UPLOAD_SPLIT_MIN_WIDTH

/**
 * Returns `true` when the Planet HUD upper dock should split into two rows on narrow viewports
 * (`< 400.dp`) while flying or at large text scale.
 */
fun shouldUseTwoRowPlanetUpperDock(
    containerWidth: Dp,
    effectiveFontScale: Float,
    fly: Boolean,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return containerWidth < PLANET_UPPER_DOCK_TWO_ROW_MAX_WIDTH &&
        (fly || safeScale > HEADER_COLLAPSE_FONT_SCALE_THRESHOLD)
}

/**
 * Returns `true` when an in-world viewport is too compact in both width (`< 340.dp`) and height
 * (`< 420.dp`) to host inline sub-view overlays cleanly.
 */
fun isCompactWorldOverlayViewport(
    containerWidth: Dp,
    containerHeight: Dp,
): Boolean = containerWidth < COMPACT_WORLD_OVERLAY_MIN_WIDTH &&
    containerHeight < COMPACT_WORLD_OVERLAY_MIN_HEIGHT

/**
 * Returns `true` when the floating map search bar and coordinate HUD should sit side-by-side
 * inside a short landscape canvas (`< 220.dp` tall and `>= 340.dp` usable width).
 */
fun shouldPlaceMapSearchAndHudSideBySide(
    availableWidth: Dp,
    availableHeight: Dp,
): Boolean = availableHeight < COMPACT_MAP_SEARCH_HUD_SIDE_BY_SIDE_MAX_HEIGHT &&
    availableWidth >= COMPACT_MAP_SEARCH_HUD_MIN_WIDTH

/**
 * Returns `true` when Theme Studio tabs should omit icons on narrow windows (`< 360.dp`) or
 * large font scales (`>= 1.5f`).
 */
fun shouldUseCompactThemeStudioTabs(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < COMPACT_AXIS_ROW_MIN_WIDTH
}

/**
 * Returns `true` when a world mode banner should switch to compact layout for large font scales,
 * narrow windows (`< 340.dp`), or short viewports below [shortViewportMaxHeight].
 */
fun shouldUseCompactWorldBanner(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
    shortViewportMaxHeight: Dp,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    val heightDp = windowClass.heightDp.dp
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < ADAPTIVE_TWO_COLUMN_MIN_WIDTH ||
        (heightDp > 0.dp && heightDp < shortViewportMaxHeight)
}

/**
 * Returns `true` when the top-center world banner slot needs extra start clearance for compact
 * widths (`< 340.dp`) or large font scales (`>= 1.5f`).
 */
fun shouldUseCompactTopBannerStartPadding(
    windowClass: LinkpointWindowClass,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        windowClass.widthDp.dp < ADAPTIVE_TWO_COLUMN_MIN_WIDTH
}

/**
 * Returns `true` when Alt Monitor tabs should scroll together with the feed in bounded short
 * sheet viewports (`< 380.dp`).
 */
fun shouldScrollAltMonitorTabsWithFeed(
    hasBoundedHeight: Boolean,
    availableHeight: Dp,
): Boolean = hasBoundedHeight && availableHeight < COMPACT_ALT_MONITOR_FEED_MIN_HEIGHT

/**
 * Returns `true` when AR spatial inspector callout metrics should render in a compact horizontal
 * strip due to compact window height or tight callout slot height (`< 120.dp`).
 */
fun shouldUseCompactInspectorCalloutRow(
    isCompactHeight: Boolean,
    availableHeight: Dp,
): Boolean = isCompactHeight || availableHeight < COMPACT_INSPECTOR_CALLOUT_ROW_MIN_HEIGHT

/**
 * Returns `true` when a settings screen footer should fold into the scrolling list on short
 * containers (`< 420.dp`) or large font scales (`>= 1.5f`).
 */
fun shouldFoldSettingsFooterIntoList(
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return availableHeight < COMPACT_FOOTER_FOLD_MIN_HEIGHT ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when a screen's search and filter header should fold into the scrolling
 * `LazyColumn` on compact-height containers (`< 480.dp`) or large font scales (`>= 1.5f`).
 */
fun shouldFoldSearchFilterHeaderIntoList(
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableHeight != Dp.Unspecified && availableHeight < COMPACT_SEARCH_HEADER_FOLD_MIN_HEIGHT) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when the Debug Settings `"Changed only"` toggle should stack below the
 * horizontal category chip strip on narrow widths (`< 400.dp`) or large font scales (`>= 1.5f`).
 */
fun shouldStackDebugFilterToggle(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < COMPACT_DEBUG_FILTER_STACK_MIN_WIDTH) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when the Texture Console search field and sort control should stack
 * vertically on narrow widths (`< 400.dp`) or large font scales (`>= 1.5f`).
 */
fun shouldStackTextureConsoleSearchAndSort(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < TEXTURE_CONSOLE_SEARCH_STACK_MIN_WIDTH) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when a `DebugSettingRow` should stack its value below the key column on narrow
 * widths (`< 360.dp`) or large font scales (`>= 1.5f`) so long values never crush the key name.
 */
fun shouldStackDebugSettingValue(
    availableWidth: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return (availableWidth != Dp.Unspecified && availableWidth < COMPACT_DEBUG_ROW_VALUE_STACK_MIN_WIDTH) ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when local chat top chrome should fold into the scrolling transcript in short
 * containers. The 280.dp threshold scales with [effectiveFontScale] (never below its 1.0x
 * value): at large text the pinned chrome plus composer grow while the transcript does not, so
 * a foldable-tabletop split pane at 1.5x crushed the transcript viewport to 71.dp, under the
 * 72.dp primary-scroll minimum. Folding the chrome into the scroll restores the viewport.
 */
fun shouldFoldChatTopChromeIntoTranscript(
    availableHeight: Dp,
    effectiveFontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(1.0f) else 1.0f
    return availableHeight < COMPACT_LOCAL_TRANSCRIPT_HEADER_FOLD_MIN_HEIGHT * safeScale
}

/**
 * Returns `true` when group detail bottom actions should fold into the scrolling list in very
 * short containers (`< 280.dp * effectiveFontScale.coerceAtLeast(1.0f)`). Scaling the threshold
 * with [effectiveFontScale] keeps `group_detail_list` above the 72.dp primary-scroll minimum on
 * compact keypad viewports at 1.5x/2.0x text scale.
 */
fun shouldFoldGroupDetailBottomActionsIntoList(
    availableHeight: Dp,
    effectiveFontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(1.0f) else 1.0f
    return availableHeight < COMPACT_GROUP_DETAIL_BOTTOM_ACTIONS_FOLD_MIN_HEIGHT * safeScale
}

/**
 * Returns `true` when Destinations Guide should manage its own vertical scroll because the
 * container is short (`< 460.dp`) or text scale is large (`>= 1.5f`).
 */
fun shouldUseOwnDestinationsScroll(
    unifiedScroll: Boolean,
    availableHeight: Dp,
    effectiveFontScale: Float,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return !unifiedScroll &&
        (safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD || availableHeight < COMPACT_DESTINATIONS_SCROLL_MIN_HEIGHT)
}

/**
 * Returns `true` when the LSL script editor body should enable outer vertical scroll in short
 * IME-reduced containers (`< 280.dp`).
 */
fun shouldUseCompactScriptEditorBodyScroll(availableHeight: Dp): Boolean = availableHeight < COMPACT_SCRIPT_EDITOR_BODY_SCROLL_MIN_HEIGHT

/**
 * Returns `true` when the script debug console should enable unified outer scrolling on short
 * or IME-reduced viewports (`< 600.dp`) or at large font scale (`>= 1.5x`) so the log list and
 * command bar are not crushed.
 */
fun shouldUseCompactScriptConsoleUnifiedScroll(
    availableHeight: Dp,
    effectiveFontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return availableHeight < COMPACT_SCRIPT_CONSOLE_UNIFIED_SCROLL_MIN_HEIGHT ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/**
 * Returns `true` when the post-disconnect chat sheet should render a unified compact list in
 * short or large-font containers (`< 360.dp * max(1.0f, fontScale)`).
 */
fun shouldUseUnifiedCompactDisconnectList(
    availableHeight: Dp,
    fontScale: Float = 1.0f,
): Boolean {
    val safeScale = if (fontScale.isFinite() && fontScale > 1.0f) fontScale else 1.0f
    return availableHeight < (COMPACT_DISCONNECT_LIST_MIN_HEIGHT.value * safeScale).dp
}

/**
 * Returns `true` when a HUD telemetry overlay (Lag Meter / Performance Overlay) is constrained
 * to a compact vertical budget (`<= 140.dp`).
 */
fun isCompactHudOverlayHeightBudget(availableHeight: Dp): Boolean = availableHeight != Dp.Unspecified && availableHeight <= COMPACT_HUD_OVERLAY_MAX_HEIGHT_BUDGET

/**
 * Returns `true` when the world D-pad toolbar should use compact layout in short containers
 * (`0.dp < availableHeight < 400.dp`).
 */
fun shouldUseCompactDpadToolbar(availableHeight: Dp): Boolean = availableHeight > 0.dp && availableHeight < COMPACT_DPAD_TOOLBAR_MIN_HEIGHT

/** Height threshold (dp) below which OfflineBuildStudioScreen switches to unified compact scroll. */
const val OFFLINE_BUILD_STUDIO_COMPACT_SCROLL_MAX_HEIGHT_DP = 440f

/**
 * Returns `true` when [OfflineBuildStudioScreen] should switch to unified compact scroll based on
 * structural window height (`< 440.dp`) or large font scale (`>= 1.5x`).
 */
fun shouldUseOfflineBuildStudioCompactScroll(
    structuralHeightDp: Float,
    fontScale: Float,
): Boolean {
    val safeScale = if (fontScale.isFinite()) fontScale.coerceAtLeast(0f) else 1.0f
    return structuralHeightDp < OFFLINE_BUILD_STUDIO_COMPACT_SCROLL_MAX_HEIGHT_DP ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
}

/** Container width threshold below which profile dialog quick actions fold into the scrollable body. */
val PROFILE_DIALOG_QUICK_ACTIONS_FOLD_MIN_WIDTH: Dp = 300.dp

/**
 * Returns `true` when profile dialog quick actions should fold into the scrolling body
 * because of IME visibility, compact unified scroll, book posture, large font scale (`>= 1.5x`),
 * or a narrow container width (`< 300.dp`).
 */
fun shouldFoldProfileQuickActionsIntoBody(
    containerWidth: Dp,
    imeVisible: Boolean,
    unifiedScroll: Boolean,
    effectiveFontScale: Float,
    isBookPosture: Boolean = false,
): Boolean {
    val safeScale = if (effectiveFontScale.isFinite()) effectiveFontScale.coerceAtLeast(0f) else 1.0f
    return imeVisible ||
        unifiedScroll ||
        isBookPosture ||
        safeScale >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD ||
        containerWidth < PROFILE_DIALOG_QUICK_ACTIONS_FOLD_MIN_WIDTH
}
