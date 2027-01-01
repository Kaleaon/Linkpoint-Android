package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
import app.linkpoint.viewer.ui.LocalWindowLayoutClass
import app.linkpoint.viewer.ui.WindowLayoutClass
import app.linkpoint.viewer.ui.currentLinkpointWindowClass
import app.linkpoint.viewer.ui.resolveAdaptiveTileColumnCount

/**
 * Minimum visible body viewport height required before [ThemedToolPanel] unpins its header and
 * footer into a single unified vertical scroll container on bounded compact-height viewports.
 * Matches `MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP` in `LayoutInvariantChecker`.
 */
val COMPACT_CHROME_MIN_BODY_HEIGHT_DP: Dp = 72.dp

/**
 * Default internal chrome reserve for titleless [ThemedBottomSheet] callers that render their own
 * headers, search bars, or action footers inside the sheet body.
 */
val COMPACT_TITLELESS_SHEET_DEFAULT_HEADER_RESERVE_DP: Dp = 240.dp

/**
 * `true` while an enclosing [ThemedToolPanel] has switched to unified vertical scrolling on a
 * compact-height viewport so child panes can avoid nested unbounded `verticalScroll` or `weight(1f)`.
 */
val LocalCompactChromeUnifiedScroll = staticCompositionLocalOf { false }

/**
 * Computes the effective remaining-body height threshold below which [ThemedToolPanel] or
 * [ThemedBottomSheet] unpins its header and footer into unified vertical scrolling.
 *
 * Sheets with fixed body headers (such as a search bar or category tab strip) declare their fixed
 * header height via [compactBodyHeaderReserve] so chrome unpins before the primary list or grid
 * starves to zero height. When [fontScale] exceeds `1.0f`, the threshold scales proportionally so
 * wrapped headers and larger accessibility typography trigger unified scrolling before middle
 * content collapses.
 */
fun resolveEffectiveCompactMinBodyHeight(
    compactMinBodyHeight: Dp = COMPACT_CHROME_MIN_BODY_HEIGHT_DP,
    compactBodyHeaderReserve: Dp = 0.dp,
    fontScale: Float = 1.0f,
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
    val safeFontScale = if (fontScale.isFinite() && fontScale > 1.0f) fontScale else 1.0f
    return ((baseMin + reserve).value * safeFontScale).dp
}

/**
 * Pure clamp for sheet/list [minHeight] and [maxHeight] bounds against an available viewport
 * [availableMaxHeight] (for example `BoxWithConstraintsScope.maxHeight`).
 *
 * When [availableMaxHeight] is finite, `effectiveMax` never exceeds [availableMaxHeight] and
 * `effectiveMin` never exceeds `effectiveMax`, preventing hardcoded floors from clipping controls
 * on compact-height landscape or IME-open screens.
 */
fun clampHeightBoundsToViewport(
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
fun Modifier.viewportBoundedHeightIn(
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
 * Resolved maximum width and height for a viewport-bounded aspect-ratio canvas.
 *
 * When [maxHeight] and [maxWidth] are [Dp.Unspecified], the canvas stays uncapped so portrait
 * phone and tablet layouts keep their full-width or multi-column proportions.
 */
data class ViewportBoundedCanvasBounds(
    val maxWidth: Dp,
    val maxHeight: Dp,
) {
    val isBounded: Boolean
        get() = maxHeight.isSpecified && maxWidth.isSpecified
}

/**
 * Computes the maximum height for an aspect-ratio canvas (such as a 1:1 parcel grid or 16:9
 * media canvas) on compact-height viewports (`windowHeightDp < compactHeightThreshold`).
 *
 * Returns [Dp.Unspecified] when [windowHeightDp] is unspecified, infinite, or at least
 * [compactHeightThreshold] (`COMPACT_HEIGHT_MIN_DP.dp`), leaving portrait phones and tablets
 * uncapped. On compact-height landscape viewports, scales [windowHeightDp] by
 * [compactHeightFraction], clamps to at least [minHeight], and never exceeds [windowHeightDp].
 */
fun resolveViewportBoundedCanvasMaxHeight(
    windowHeightDp: Dp,
    compactHeightFraction: Float,
    minHeight: Dp = 140.dp,
    compactHeightThreshold: Dp = COMPACT_HEIGHT_MIN_DP.dp,
): Dp {
    if (!windowHeightDp.isSpecified || windowHeightDp == Dp.Infinity) {
        return Dp.Unspecified
    }
    val safeWindowHeight = windowHeightDp.coerceAtLeast(0.dp)
    if (safeWindowHeight >= compactHeightThreshold.coerceAtLeast(0.dp)) {
        return Dp.Unspecified
    }
    val safeFraction = if (compactHeightFraction.isFinite()) {
        compactHeightFraction.coerceIn(0f, 1f)
    } else {
        0f
    }
    val safeMinHeight = if (minHeight.isSpecified) {
        minHeight.coerceAtLeast(0.dp).coerceAtMost(safeWindowHeight)
    } else {
        0.dp
    }
    val scaledHeight = (safeWindowHeight.value * safeFraction).dp
    return scaledHeight.coerceAtLeast(safeMinHeight).coerceAtMost(safeWindowHeight)
}

/**
 * Resolves paired `(maxWidth, maxHeight)` bounds for an aspect-ratio canvas so applying
 * `aspectRatio(aspectRatio)` scales both dimensions proportionally without cropping.
 */
fun resolveViewportBoundedCanvasBounds(
    windowHeightDp: Dp,
    aspectRatio: Float,
    compactHeightFraction: Float,
    minHeight: Dp = 140.dp,
    compactHeightThreshold: Dp = COMPACT_HEIGHT_MIN_DP.dp,
): ViewportBoundedCanvasBounds {
    val safeAspectRatio = if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 1f
    val maxHeight = resolveViewportBoundedCanvasMaxHeight(
        windowHeightDp = windowHeightDp,
        compactHeightFraction = compactHeightFraction,
        minHeight = minHeight,
        compactHeightThreshold = compactHeightThreshold,
    )
    if (!maxHeight.isSpecified) {
        return ViewportBoundedCanvasBounds(
            maxWidth = Dp.Unspecified,
            maxHeight = Dp.Unspecified,
        )
    }
    return ViewportBoundedCanvasBounds(
        maxWidth = (maxHeight.value * safeAspectRatio).dp,
        maxHeight = maxHeight,
    )
}

/**
 * Sizes an aspect-ratio canvas (`1:1`, `16:9`, etc.) so it stays full-width (or [widthFraction]
 * in multi-column layouts) on portrait phones and tablets, while capping height to a compact
 * fraction of the window height on compact-height landscape viewports (`< COMPACT_HEIGHT_MIN_DP`)
 * and deriving the matching maximum width from `maxHeight * ratio`.
 */
@Composable
fun Modifier.viewportBoundedAspectRatio(
    ratio: Float,
    compactHeightFraction: Float,
    minHeight: Dp = 140.dp,
    widthFraction: Float = 1f,
): Modifier {
    val ambientLayout = LocalWindowLayoutClass.current
    val effectiveWindowHeightDp = if (ambientLayout != WindowLayoutClass.DEFAULT) {
        ambientLayout.heightDp.dp
    } else {
        currentLinkpointWindowClass().heightDp.dp
    }
    val bounds = resolveViewportBoundedCanvasBounds(
        windowHeightDp = effectiveWindowHeightDp,
        aspectRatio = ratio,
        compactHeightFraction = compactHeightFraction,
        minHeight = minHeight,
    )
    return if (bounds.isBounded) {
        this
            .cappedFractionalWidth(fraction = widthFraction, maxWidth = bounds.maxWidth)
            .heightIn(max = bounds.maxHeight)
            .aspectRatio(ratio)
    } else {
        this
            .fillMaxWidth(widthFraction)
            .aspectRatio(ratio)
    }
}

/**
 * Resolved `minLines` and `maxLines` bounds for multiline text editor inputs inside modals.
 */
data class AdaptiveEditorLineBounds(
    val minLines: Int,
    val maxLines: Int,
)

/**
 * Pure line-bound resolver for multiline modal text editors (such as `NotecardEditorDialog`).
 *
 * Switches to compact [compactMinLines]..[compactMaxLines] bounds when:
 * - [windowHeightDp] is a finite height strictly below [compactHeightThreshold] (`COMPACT_HEIGHT_MIN_DP.dp`),
 * - [isImeVisible] is `true`, or
 * - [effectiveFontScale] is finite and at least [largeFontThreshold] (`LARGE_FONT_COLLAPSE_SCALE_THRESHOLD`, `1.5f`).
 *
 * Otherwise preserves [standardMinLines]..[standardMaxLines] on standard portrait phone and tablet
 * viewports. Returned bounds are always clamped so `1 <= minLines <= maxLines`.
 */
fun resolveAdaptiveEditorLineBounds(
    windowHeightDp: Dp,
    isImeVisible: Boolean,
    effectiveFontScale: Float = 1.0f,
    standardMinLines: Int = 7,
    standardMaxLines: Int = 14,
    compactMinLines: Int = 3,
    compactMaxLines: Int = 6,
    compactHeightThreshold: Dp = COMPACT_HEIGHT_MIN_DP.dp,
    largeFontThreshold: Float = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
): AdaptiveEditorLineBounds {
    val safeThreshold = if (compactHeightThreshold.isSpecified) {
        compactHeightThreshold.coerceAtLeast(0.dp)
    } else {
        COMPACT_HEIGHT_MIN_DP.dp
    }
    val isCompactHeight = windowHeightDp.isSpecified &&
        windowHeightDp != Dp.Infinity &&
        windowHeightDp.coerceAtLeast(0.dp) < safeThreshold
    val safeFontThreshold = if (largeFontThreshold.isFinite()) {
        largeFontThreshold
    } else {
        LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
    }
    val isLargeFont = effectiveFontScale.isFinite() && effectiveFontScale >= safeFontThreshold
    val useCompact = isCompactHeight || isImeVisible || isLargeFont
    val rawMin = if (useCompact) compactMinLines else standardMinLines
    val rawMax = if (useCompact) compactMaxLines else standardMaxLines
    val safeMin = rawMin.coerceAtLeast(1)
    val safeMax = rawMax.coerceAtLeast(safeMin)
    return AdaptiveEditorLineBounds(
        minLines = safeMin,
        maxLines = safeMax,
    )
}

/**
 * Shared aspect-ratio preview container built on [viewportBoundedAspectRatio] that centers a
 * 3D or media preview horizontally while capping its height to `minOf(aspectHeight, maxViewportFraction)`
 * on compact-height landscape viewports and preserving [aspectRatio] without cropping.
 *
 * Portrait phones and tablets remain full-width (or [widthFraction]) at their natural [aspectRatio].
 */
@Composable
fun ViewportBoundedPreviewContainer(
    aspectRatio: Float,
    compactHeightFraction: Float,
    modifier: Modifier = Modifier,
    previewModifier: Modifier = Modifier,
    minHeight: Dp = 140.dp,
    widthFraction: Float = 1f,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .viewportBoundedAspectRatio(
                    ratio = aspectRatio,
                    compactHeightFraction = compactHeightFraction,
                    minHeight = minHeight,
                    widthFraction = widthFraction,
                )
                .then(previewModifier),
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}

/**
 * Static keyed slot (header or footer item) for [CompactChromeAdaptiveList].
 */
class CompactChromeAdaptiveListSlot(
    val key: Any,
    val content: @Composable () -> Unit,
)

/**
 * Section descriptor for multi-section [CompactChromeAdaptiveList] containers, supporting
 * heterogeneous section item types, optional headers, empty states, and indexed item rendering.
 */
class CompactChromeAdaptiveListSection<T>(
    val id: String,
    val items: List<T>,
    val key: ((T) -> Any)? = null,
    val header: (@Composable () -> Unit)? = null,
    val emptyContent: (@Composable () -> Unit)? = null,
    val itemContent: @Composable (Int, T) -> Unit,
) {
    internal fun itemKey(index: Int): Any = key?.invoke(items[index]) ?: "${id}_$index"

    @Composable
    internal fun ItemAt(index: Int) {
        itemContent(index, items[index])
    }
}

/**
 * Shared compact-aware list container supporting optional header/footer slots.
 *
 * Renders a [LazyColumn] when enclosing chrome is pinned (`LocalCompactChromeUnifiedScroll.current == false`),
 * and switches to a non-lazy [Column] when unified vertical scrolling is active so child lists
 * never throw `IllegalStateException` from infinite max-height constraints inside an ancestor
 * `verticalScroll`. Per-item composition identity, focus, and local state are preserved across
 * unified-scroll transitions via keyed [movableContentOf] slots.
 */
@Composable
fun <T> CompactChromeAdaptiveList(
    items: List<T>,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    key: ((T) -> Any)? = null,
    headerSlots: List<CompactChromeAdaptiveListSlot> = emptyList(),
    footerSlots: List<CompactChromeAdaptiveListSlot> = emptyList(),
    emptyContent: (@Composable () -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val currentItemContent by rememberUpdatedState(itemContent)
    CompactChromeAdaptiveList(
        sections = listOf(
            CompactChromeAdaptiveListSection(
                id = "default",
                items = items,
                key = key,
                emptyContent = emptyContent,
                itemContent = { _, item -> currentItemContent(item) },
            ),
        ),
        modifier = modifier,
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = verticalArrangement,
        headerSlots = headerSlots,
        footerSlots = footerSlots,
    )
}

/**
 * Multi-section overload of [CompactChromeAdaptiveList] supporting heterogeneous sections,
 * indexed item rendering, and optional header/footer slots while preserving per-slot composition
 * identity across [LocalCompactChromeUnifiedScroll] transitions.
 */
@Composable
fun CompactChromeAdaptiveList(
    sections: List<CompactChromeAdaptiveListSection<*>>,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    headerSlots: List<CompactChromeAdaptiveListSlot> = emptyList(),
    footerSlots: List<CompactChromeAdaptiveListSlot> = emptyList(),
) {
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val focusControllerCache = remember {
        mutableMapOf<Any, MovableFocusController>()
    }
    focusControllerCache.values.forEach { it.onTransitionKey(unifiedScroll) }
    val movableSlotCache = remember {
        mutableMapOf<Any, @Composable (@Composable () -> Unit, MovableFocusController) -> Unit>()
    }
    val movableItemCache = remember {
        mutableMapOf<Any, @Composable (CompactChromeAdaptiveListSection<*>, Int, MovableFocusController) -> Unit>()
    }
    val renderMovableSlot = remember(movableSlotCache, focusControllerCache) {
        @Composable { slotKey: Any, slotContent: @Composable () -> Unit ->
            val currentSlotContent by rememberUpdatedState(slotContent)
            val slot = movableSlotCache.getOrPut(slotKey) {
                movableContentOf { content, focusController ->
                    Box(modifier = Modifier.movableFocusPreserving(focusController)) {
                        content()
                    }
                }
            }
            val focusController = focusControllerCache.getOrPut(slotKey) {
                MovableFocusController(unifiedScroll)
            }
            slot(currentSlotContent, focusController)
        }
    }
    val renderMovableItem = remember(movableItemCache, focusControllerCache) {
        @Composable { slotKey: Any, section: CompactChromeAdaptiveListSection<*>, index: Int ->
            val slot = movableItemCache.getOrPut(slotKey) {
                movableContentOf { currentSection, currentIndex, focusController ->
                    Box(modifier = Modifier.movableFocusPreserving(focusController)) {
                        currentSection.ItemAt(currentIndex)
                    }
                }
            }
            val focusController = focusControllerCache.getOrPut(slotKey) {
                MovableFocusController(unifiedScroll)
            }
            slot(section, index, focusController)
        }
    }
    val activeSlotKeys = buildSet {
        for (slot in headerSlots) {
            val _ = add("header_slot_${slot.key}")
        }
        for (section in sections) {
            if (section.header != null) {
                val _ = add("section_header_${section.id}")
            }
            if (section.items.isEmpty() && section.emptyContent != null) {
                val _ = add("section_empty_${section.id}")
            }
        }
        for (slot in footerSlots) {
            val _ = add("footer_slot_${slot.key}")
        }
    }
    val activeItemKeys = buildSet {
        for (section in sections) {
            for (index in section.items.indices) {
                val _ = add("section_item_${section.id}_${section.itemKey(index)}")
            }
        }
    }
    SideEffect {
        val _ = movableSlotCache.keys.retainAll(activeSlotKeys)
        val _ = movableItemCache.keys.retainAll(activeItemKeys)
        val _ = focusControllerCache.keys.retainAll(activeSlotKeys + activeItemKeys)
    }

    if (unifiedScroll) {
        Column(
            modifier = modifier.padding(contentPadding),
            verticalArrangement = verticalArrangement,
        ) {
            for (slot in headerSlots) {
                key("header_slot_${slot.key}") {
                    renderMovableSlot("header_slot_${slot.key}", slot.content)
                }
            }
            for (section in sections) {
                section.header?.let { header ->
                    key("section_header_${section.id}") {
                        renderMovableSlot("section_header_${section.id}", header)
                    }
                }
                if (section.items.isEmpty()) {
                    section.emptyContent?.let { empty ->
                        key("section_empty_${section.id}") {
                            renderMovableSlot("section_empty_${section.id}", empty)
                        }
                    }
                }
                for (index in section.items.indices) {
                    val itemKey = section.itemKey(index)
                    val slotKey = "section_item_${section.id}_$itemKey"
                    key(slotKey) {
                        renderMovableItem(slotKey, section, index)
                    }
                }
            }
            for (slot in footerSlots) {
                key("footer_slot_${slot.key}") {
                    renderMovableSlot("footer_slot_${slot.key}", slot.content)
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
            for (slot in headerSlots) {
                val slotKey = "header_slot_${slot.key}"
                item(key = slotKey) {
                    renderMovableSlot(slotKey, slot.content)
                }
            }
            for (section in sections) {
                section.header?.let { header ->
                    val slotKey = "section_header_${section.id}"
                    item(key = slotKey) {
                        renderMovableSlot(slotKey, header)
                    }
                }
                if (section.items.isEmpty()) {
                    section.emptyContent?.let { empty ->
                        val slotKey = "section_empty_${section.id}"
                        item(key = slotKey) {
                            renderMovableSlot(slotKey, empty)
                        }
                    }
                }
                items(
                    count = section.items.size,
                    key = { index -> "section_item_${section.id}_${section.itemKey(index)}" },
                ) { index ->
                    val slotKey = "section_item_${section.id}_${section.itemKey(index)}"
                    renderMovableItem(slotKey, section, index)
                }
            }
            for (slot in footerSlots) {
                val slotKey = "footer_slot_${slot.key}"
                item(key = slotKey) {
                    renderMovableSlot(slotKey, slot.content)
                }
            }
        }
    }
}

/**
 * Section descriptor for [CompactChromeAdaptiveGrid], supporting optional full-span section
 * headers and empty states alongside adaptive grid cells.
 */
class CompactChromeAdaptiveGridSection<T>(
    val id: String,
    val items: List<T>,
    val key: (T) -> Any,
    val header: (@Composable () -> Unit)? = null,
    val emptyContent: (@Composable () -> Unit)? = null,
)

internal const val ADAPTIVE_GRID_FONT_SCALE_MIN: Float = 1.0f
internal const val ADAPTIVE_GRID_FONT_SCALE_MAX: Float = 2.0f

/**
 * Pure font-scale sizing helper for adaptive grids. Scales [baseMinSize] proportionally by
 * [effectiveFontScale] clamped to `1.0f..2.0f` so grids preserve their 1.0x column count on
 * standard text sizes and smoothly reduce column count as accessibility font scale grows.
 */
fun resolveAdaptiveGridMinCellSize(
    baseMinSize: Dp,
    effectiveFontScale: Float,
): Dp {
    if (!baseMinSize.isSpecified || baseMinSize <= 0.dp) return baseMinSize
    val safeScale = if (effectiveFontScale.isFinite()) {
        effectiveFontScale.coerceIn(ADAPTIVE_GRID_FONT_SCALE_MIN, ADAPTIVE_GRID_FONT_SCALE_MAX)
    } else {
        ADAPTIVE_GRID_FONT_SCALE_MIN
    }
    return (baseMinSize.value * safeScale).dp
}

/**
 * Composable helper scaling [baseMinSize] using [currentLinkpointWindowClass]'s
 * `effectiveFontScale` so adaptive grids collapse to fewer columns as text grows.
 */
@Composable
fun adaptiveGridMinCellSize(baseMinSize: Dp): Dp = resolveAdaptiveGridMinCellSize(
    baseMinSize = baseMinSize,
    effectiveFontScale = currentLinkpointWindowClass().effectiveFontScale,
)

/**
 * Shared compact-aware adaptive grid container.
 *
 * Resolves column counts via [resolveAdaptiveTileColumnCount] (bounded by [maxColumns], collapsing
 * to a single column when `effectiveFontScale >= collapseFontScale` unless [collapseFontScale] is
 * `null`), subtracting horizontal [contentPadding] from available width. Renders a
 * [LazyVerticalGrid] with [GridCells.Fixed] when enclosing chrome is pinned
 * (`LocalCompactChromeUnifiedScroll.current == false`), and switches to a non-lazy [Column] of
 * equal-weight [Row]s when unified vertical scrolling is active so grid cells remain visible,
 * scrollable, and crash-free inside compact-height viewports.
 */
@Composable
fun <T> CompactChromeAdaptiveGrid(
    sections: List<CompactChromeAdaptiveGridSection<T>>,
    minCellSize: Dp,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.microSpacing,
    maxColumns: Int = 4,
    collapseFontScale: Float? = LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
    itemContent: @Composable (T) -> Unit,
) {
    val effectiveFontScale = currentLinkpointWindowClass().effectiveFontScale
    val scaledMinCellSize = resolveAdaptiveGridMinCellSize(
        baseMinSize = minCellSize,
        effectiveFontScale = effectiveFontScale,
    )
    val layoutDirection = LocalLayoutDirection.current
    val horizontalContentPadding =
        contentPadding.calculateStartPadding(layoutDirection) +
            contentPadding.calculateEndPadding(layoutDirection)
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val currentItemContent by rememberUpdatedState(itemContent)
    val focusControllerCache = remember {
        mutableMapOf<Any, MovableFocusController>()
    }
    focusControllerCache.values.forEach { it.onTransitionKey(unifiedScroll) }
    val movableSlotCache = remember {
        mutableMapOf<Any, @Composable (@Composable () -> Unit, MovableFocusController) -> Unit>()
    }
    val movableItemCache = remember {
        mutableMapOf<Any, @Composable (T, MovableFocusController) -> Unit>()
    }
    val renderMovableSlot = remember(movableSlotCache, focusControllerCache) {
        @Composable { slotKey: Any, slotContent: @Composable () -> Unit ->
            val currentSlotContent by rememberUpdatedState(slotContent)
            val slot = movableSlotCache.getOrPut(slotKey) {
                movableContentOf { content, focusController ->
                    Box(modifier = Modifier.movableFocusPreserving(focusController)) {
                        content()
                    }
                }
            }
            val focusController = focusControllerCache.getOrPut(slotKey) {
                MovableFocusController(unifiedScroll)
            }
            slot(currentSlotContent, focusController)
        }
    }
    val renderMovableItem = remember(movableItemCache, focusControllerCache) {
        @Composable { slotKey: Any, entry: T ->
            val slot = movableItemCache.getOrPut(slotKey) {
                movableContentOf { currentEntry, focusController ->
                    Box(modifier = Modifier.movableFocusPreserving(focusController)) {
                        currentItemContent(currentEntry)
                    }
                }
            }
            val focusController = focusControllerCache.getOrPut(slotKey) {
                MovableFocusController(unifiedScroll)
            }
            slot(entry, focusController)
        }
    }
    val activeSlotKeys = buildSet {
        for (section in sections) {
            if (section.header != null) {
                val _ = add("header_${section.id}")
            }
            if (section.items.isEmpty() && section.emptyContent != null) {
                val _ = add("empty_${section.id}")
            }
        }
    }
    val activeItemKeys = buildSet {
        for (section in sections) {
            for (entry in section.items) {
                val _ = add("item_${section.id}_${section.key(entry)}")
            }
        }
    }
    SideEffect {
        val _ = movableSlotCache.keys.retainAll(activeSlotKeys)
        val _ = movableItemCache.keys.retainAll(activeItemKeys)
        val _ = focusControllerCache.keys.retainAll(activeSlotKeys + activeItemKeys)
    }

    BoxWithConstraints(
        modifier = modifier,
        propagateMinConstraints = true,
    ) {
        val availableWidth = if (maxWidth.isSpecified) {
            (maxWidth - horizontalContentPadding).coerceAtLeast(0.dp)
        } else {
            0.dp
        }
        val columns = resolveAdaptiveTileColumnCount(
            containerWidth = availableWidth,
            effectiveFontScale = if (collapseFontScale != null) effectiveFontScale else 1.0f,
            minColumnWidth = scaledMinCellSize,
            horizontalSpacing = horizontalSpacing,
            maxColumns = maxColumns,
            collapseFontScale = collapseFontScale ?: LARGE_FONT_COLLAPSE_SCALE_THRESHOLD,
        )
        if (unifiedScroll) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                for (section in sections) {
                    key("section_${section.id}") {
                        section.header?.let { headerContent ->
                            renderMovableSlot("header_${section.id}", headerContent)
                        }
                        if (section.items.isEmpty()) {
                            section.emptyContent?.let { empty ->
                                renderMovableSlot("empty_${section.id}", empty)
                            }
                        }
                        val rows = section.items.chunked(columns)
                        for (rowItems in rows) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (entry in rowItems) {
                                    val itemSlotKey = "item_${section.id}_${section.key(entry)}"
                                    key(itemSlotKey) {
                                        Box(
                                            modifier = Modifier.weight(1f),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            renderMovableItem(itemSlotKey, entry)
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
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                for (section in sections) {
                    section.header?.let { headerContent ->
                        item(
                            key = "header_${section.id}",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            renderMovableSlot("header_${section.id}", headerContent)
                        }
                    }
                    if (section.items.isEmpty()) {
                        section.emptyContent?.let { empty ->
                            item(
                                key = "empty_${section.id}",
                                span = { GridItemSpan(maxLineSpan) },
                            ) {
                                renderMovableSlot("empty_${section.id}", empty)
                            }
                        }
                    }
                    items(
                        items = section.items,
                        key = section.key,
                    ) { entry ->
                        renderMovableItem("item_${section.id}_${section.key(entry)}", entry)
                    }
                }
            }
        }
    }
}

/**
 * Shared compact-aware vertical scroll modifier for scrollable `Column` / `Box` bodies inside
 * adaptive [ThemedBottomSheet], [ThemedToolPanel], or [ThemedDialog] hosts.
 *
 * When enclosing chrome is pinned (`LocalCompactChromeUnifiedScroll.current == false`), optionally
 * applies `weight(1f, fill = fill)` within [columnScope] and attaches [verticalScroll] with
 * [state] when [enabled] is `true`. When unified vertical scrolling is active
 * (`LocalCompactChromeUnifiedScroll.current == true`), omits both `weight` and `verticalScroll`
 * so the enclosing host owns the single vertical scroll pass and child bodies never throw
 * `IllegalStateException` from infinite max-height constraints.
 */
@Composable
fun Modifier.compactChromeAdaptiveVerticalScroll(
    columnScope: ColumnScope? = null,
    state: ScrollState = rememberScrollState(),
    enabled: Boolean = true,
    fill: Boolean = false,
): Modifier {
    if (LocalCompactChromeUnifiedScroll.current) {
        return this
    }
    val weighted = if (columnScope != null) {
        with(columnScope) {
            this@compactChromeAdaptiveVerticalScroll.weight(1f, fill = fill)
        }
    } else {
        this
    }
    return if (enabled) {
        weighted.verticalScroll(state)
    } else {
        weighted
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
fun ColumnScope.CompactDockedScrollableBody(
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
