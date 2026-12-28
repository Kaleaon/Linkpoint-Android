package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.LocalWindowLayoutClass
import app.linkpoint.viewer.ui.WindowLayoutClass
import app.linkpoint.viewer.ui.rememberWindowHeightDp

/**
 * Minimum visible body viewport height required before [ThemedToolPanel] unpins its header and
 * footer into a single unified vertical scroll container on bounded compact-height viewports.
 * Matches `MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP` in `LayoutInvariantChecker`.
 */
internal val COMPACT_CHROME_MIN_BODY_HEIGHT_DP: Dp = 72.dp

/**
 * `true` while an enclosing [ThemedToolPanel] has switched to unified vertical scrolling on a
 * compact-height viewport so child panes can avoid nested unbounded `verticalScroll` or `weight(1f)`.
 */
internal val LocalCompactChromeUnifiedScroll = compositionLocalOf { false }

/**
 * Computes the effective remaining-body height threshold below which [ThemedToolPanel] unpins its
 * header and footer into unified vertical scrolling.
 *
 * Sheets with fixed body headers (such as a search bar or category tab strip) declare their fixed
 * header height via [compactBodyHeaderReserve] so chrome unpins before the primary list or grid
 * starves to zero height.
 */
internal fun resolveEffectiveCompactMinBodyHeight(
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
): Dp {
    val baseMin = if (compactMinBodyHeight.isSpecified) {
        compactMinBodyHeight.coerceAtLeast(0.dp)
    } else {
        COMPACT_CHROME_MIN_BODY_HEIGHT_DP
    }
    val reserve = if (compactBodyHeaderReserve.isSpecified) {
        compactBodyHeaderReserve.coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    return baseMin + reserve
}

/**
 * Pure clamp for sheet/list [minHeight] and [maxHeight] bounds against an available viewport
 * [availableMaxHeight] (for example `BoxWithConstraintsScope.maxHeight`).
 *
 * When [availableMaxHeight] is finite, `effectiveMax` never exceeds [availableMaxHeight] and
 * `effectiveMin` never exceeds `effectiveMax`, preventing hardcoded floors from clipping controls
 * on compact-height landscape or IME-open screens.
 */
internal fun clampHeightBoundsToViewport(
    availableMaxHeight: Dp,
    minHeight: Dp = Dp.Unspecified,
    maxHeight: Dp = Dp.Unspecified,
): Pair<Dp, Dp> {
    if (!availableMaxHeight.isSpecified || availableMaxHeight == Dp.Infinity) {
        return minHeight to maxHeight
    }
    val boundedAvailable = availableMaxHeight.coerceAtLeast(0.dp)
    val effectiveMax = if (maxHeight.isSpecified) {
        maxHeight.coerceAtMost(boundedAvailable)
    } else {
        boundedAvailable
    }
    val effectiveMin = if (minHeight.isSpecified) {
        minHeight.coerceAtMost(effectiveMax)
    } else {
        Dp.Unspecified
    }
    return effectiveMin to effectiveMax
}

/**
 * Applies [heightIn] with [minHeight] and [maxHeight] clamped to [availableMaxHeight] so sheets
 * and lists never force a minimum height larger than the visible viewport.
 */
internal fun Modifier.viewportBoundedHeightIn(
    availableMaxHeight: Dp,
    minHeight: Dp = Dp.Unspecified,
    maxHeight: Dp = Dp.Unspecified,
): Modifier {
    val (clampedMin, clampedMax) = clampHeightBoundsToViewport(
        availableMaxHeight = availableMaxHeight,
        minHeight = minHeight,
        maxHeight = maxHeight,
    )
    return heightIn(min = clampedMin, max = clampedMax)
}

/**
 * Default fraction of compact window height (`< COMPACT_HEIGHT_MIN_DP`) allocated to
 * aspect-ratio canvases (such as the 1:1 parcel grid and 16:9 shared media player) so controls
 * above and below remain reachable on landscape phones.
 */
internal const val COMPACT_HEIGHT_CANVAS_DEFAULT_FRACTION: Float = 0.55f

/**
 * Default minimum height floor for compact-height aspect-ratio canvases so extremely short
 * viewports keep a usable preview surface without exceeding the available window height.
 */
internal val COMPACT_HEIGHT_CANVAS_DEFAULT_MIN_DP: Dp = 140.dp

/**
 * Computes the maximum height cap for an aspect-ratio canvas on compact-height viewports
 * (`windowHeight < COMPACT_HEIGHT_MIN_DP.dp`, such as phones in landscape).
 *
 * Returns [Dp.Unspecified] when [windowHeight] is unspecified, non-finite, non-positive, or at
 * least [COMPACT_HEIGHT_MIN_DP] so portrait phones and tablets keep their uncapped proportions.
 * On compact-height viewports, computes `windowHeight * compactHeightFraction` clamped to at
 * least [minCompactHeight] while never exceeding [windowHeight].
 */
internal fun resolveViewportBoundedCanvasMaxHeight(
    windowHeight: Dp,
    compactHeightFraction: Float = COMPACT_HEIGHT_CANVAS_DEFAULT_FRACTION,
    minCompactHeight: Dp = COMPACT_HEIGHT_CANVAS_DEFAULT_MIN_DP,
): Dp {
    if (!windowHeight.isSpecified || windowHeight == Dp.Infinity || windowHeight <= 0.dp) {
        return Dp.Unspecified
    }
    if (windowHeight >= COMPACT_HEIGHT_MIN_DP.dp) {
        return Dp.Unspecified
    }
    val safeFraction = if (compactHeightFraction.isFinite()) {
        compactHeightFraction.coerceIn(0f, 1f)
    } else {
        COMPACT_HEIGHT_CANVAS_DEFAULT_FRACTION
    }
    val safeMin = if (minCompactHeight.isSpecified) {
        minCompactHeight.coerceAtLeast(0.dp)
    } else {
        0.dp
    }
    val proportional = windowHeight * safeFraction
    return proportional.coerceAtLeast(safeMin).coerceAtMost(windowHeight)
}

/**
 * Applies [fillMaxWidth] (`[widthFraction]`) and [aspectRatio] (`[ratio]`) while capping the
 * canvas height on compact-height viewports (`< COMPACT_HEIGHT_MIN_DP`) via
 * [resolveViewportBoundedCanvasMaxHeight].
 *
 * When a compact-height cap is active, the matching maximum width (`maxHeight * ratio`) is applied
 * via [widthIn] before [fillMaxWidth] and [aspectRatio] so exact 1:1 or 16:9 geometry is preserved
 * instead of cropping or distorting the canvas. On portrait phones and tablets, this delegates
 * directly to `fillMaxWidth(widthFraction).aspectRatio(ratio)`.
 */
@Composable
internal fun Modifier.viewportBoundedAspectRatio(
    ratio: Float,
    widthFraction: Float = 1f,
    compactHeightFraction: Float = COMPACT_HEIGHT_CANVAS_DEFAULT_FRACTION,
    minCompactHeight: Dp = COMPACT_HEIGHT_CANVAS_DEFAULT_MIN_DP,
    matchHeightConstraintsFirst: Boolean = false,
): Modifier {
    val safeRatio = if (ratio.isFinite() && ratio > 0f) ratio else 1f
    val safeWidthFraction = if (widthFraction.isFinite()) widthFraction.coerceIn(0f, 1f) else 1f
    val layoutClass = LocalWindowLayoutClass.current
    val liveWindowHeight = rememberWindowHeightDp()
    val effectiveWindowHeight = when {
        layoutClass != WindowLayoutClass.DEFAULT -> layoutClass.heightDp.dp
        liveWindowHeight > 0.dp -> liveWindowHeight
        else -> layoutClass.heightDp.dp
    }
    val maxCanvasHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeight = effectiveWindowHeight,
        compactHeightFraction = compactHeightFraction,
        minCompactHeight = minCompactHeight,
    )
    return if (maxCanvasHeight.isSpecified) {
        val maxCanvasWidth = maxCanvasHeight * safeRatio
        this
            .widthIn(max = maxCanvasWidth)
            .heightIn(max = maxCanvasHeight)
            .fillMaxWidth(safeWidthFraction)
            .aspectRatio(safeRatio, matchHeightConstraintsFirst = matchHeightConstraintsFirst)
    } else {
        this
            .fillMaxWidth(safeWidthFraction)
            .aspectRatio(safeRatio, matchHeightConstraintsFirst = matchHeightConstraintsFirst)
    }
}

/**
 * Shared compact-aware list container.
 *
 * Renders a [LazyColumn] when enclosing chrome is pinned (`LocalCompactChromeUnifiedScroll.current == false`),
 * and switches to a non-lazy [Column] when unified vertical scrolling is active so child lists
 * never throw `IllegalStateException` from infinite max-height constraints inside an ancestor
 * `verticalScroll`.
 */
@Composable
internal fun <T> CompactChromeAdaptiveList(
    items: List<T>,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    key: ((T) -> Any)? = null,
    emptyContent: (@Composable () -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    if (LocalCompactChromeUnifiedScroll.current) {
        Column(
            modifier = modifier.padding(contentPadding),
            verticalArrangement = verticalArrangement,
        ) {
            if (items.isEmpty()) {
                emptyContent?.invoke()
            } else {
                for (item in items) {
                    if (key != null) {
                        key(key(item)) {
                            itemContent(item)
                        }
                    } else {
                        itemContent(item)
                    }
                }
            }
        }
    } else {
        LazyColumn(
            state = state,
            modifier = modifier,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
        ) {
            if (items.isEmpty() && emptyContent != null) {
                item(key = "compact_adaptive_list_empty") {
                    emptyContent()
                }
            } else {
                items(
                    items = items,
                    key = key,
                ) { item ->
                    itemContent(item)
                }
            }
        }
    }
}

/**
 * Section descriptor for [CompactChromeAdaptiveGrid], supporting optional full-span section
 * headers and empty states alongside adaptive grid cells.
 */
internal class CompactChromeAdaptiveGridSection<T>(
    val id: String,
    val items: List<T>,
    val key: (T) -> Any,
    val header: (@Composable () -> Unit)? = null,
    val emptyContent: (@Composable () -> Unit)? = null,
)

/**
 * Shared compact-aware adaptive grid container.
 *
 * Renders a [LazyVerticalGrid] with [GridCells.Adaptive] when enclosing chrome is pinned
 * (`LocalCompactChromeUnifiedScroll.current == false`), and switches to a non-lazy [Column] of
 * equal-weight [Row]s when unified vertical scrolling is active so grid cells remain visible,
 * scrollable, and crash-free inside compact-height viewports.
 */
@Composable
internal fun <T> CompactChromeAdaptiveGrid(
    sections: List<CompactChromeAdaptiveGridSection<T>>,
    minCellSize: Dp,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    itemContent: @Composable (T) -> Unit,
) {
    if (LocalCompactChromeUnifiedScroll.current) {
        BoxWithConstraints(modifier = modifier) {
            val step = (minCellSize + horizontalSpacing).coerceAtLeast(1.dp)
            val columns = if (maxWidth.isSpecified && maxWidth != Dp.Infinity) {
                ((maxWidth + horizontalSpacing) / step).toInt().coerceAtLeast(1)
            } else {
                1
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                for (section in sections) {
                    key("section_${section.id}") {
                        section.header?.invoke()
                        if (section.items.isEmpty()) {
                            section.emptyContent?.invoke()
                        } else {
                            val rows = section.items.chunked(columns)
                            for (rowItems in rows) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    for (entry in rowItems) {
                                        key(section.key(entry)) {
                                            Box(
                                                modifier = Modifier.weight(1f),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                itemContent(entry)
                                            }
                                        }
                                    }
                                    repeat(columns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = minCellSize),
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            modifier = modifier,
        ) {
            for (section in sections) {
                section.header?.let { headerContent ->
                    item(
                        key = "header_${section.id}",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        headerContent()
                    }
                }
                if (section.items.isEmpty()) {
                    section.emptyContent?.let { empty ->
                        item(
                            key = "empty_${section.id}",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            empty()
                        }
                    }
                } else {
                    items(
                        items = section.items,
                        key = section.key,
                    ) { entry ->
                        itemContent(entry)
                    }
                }
            }
        }
    }
}

/**
 * Opt-in bounded vertical scroll wrapper for docked viewport tool bodies (such as
 * `WorldDockedViewportHostFrame`) that do not wrap themselves in [ThemedToolPanel].
 *
 * Uses `weight(1f, fill = false)` inside the enclosing docked sheet `Column` so the drag handle
 * stays pinned and its vertical detent/dismiss gestures remain unaffected while the tool body
 * scrolls cleanly under compact landscape detents.
 */
@Composable
internal fun ColumnScope.CompactDockedScrollableBody(
    scrollable: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (scrollable) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            content = content,
        )
    } else {
        content()
    }
}
