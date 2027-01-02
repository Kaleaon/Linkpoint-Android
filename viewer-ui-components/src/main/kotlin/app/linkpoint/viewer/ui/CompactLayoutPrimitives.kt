package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.movableFocusPreserving

/**
 * Effective font scale threshold at or above which compact layout primitives stack controls
 * vertically to prevent crowding and label clipping on phones.
 */
const val COMPACT_FONT_SCALE_BREAKPOINT: Float = 1.5f

/**
 * Height threshold below which modal sheets and compact footers switch to space-saving
 * vertical layouts (e.g. `320x533dp` flip phones and short landscape viewports).
 */
val COMPACT_VIEWPORT_HEIGHT_BREAKPOINT: Dp = 600.dp

/**
 * Returns `true` when the active window width is strictly below
 * [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`) or when [currentEffectiveFontScale] is at
 * least [COMPACT_FONT_SCALE_BREAKPOINT] (`1.5f`).
 */
@Composable
fun rememberIsUltraCompactWidth(): Boolean {
    val windowWidth = rememberWindowWidthDp()
    val fontScale = currentEffectiveFontScale()
    return (windowWidth > 0.dp && windowWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT) ||
        fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
}

/**
 * Returns `true` when the active window is narrower than [minWidth] (`360.dp`), shorter than
 * [minHeight] (`600.dp`), or when [currentEffectiveFontScale] is at least
 * [COMPACT_FONT_SCALE_BREAKPOINT] (`1.5f`). Viewports at or above both thresholds with standard
 * font scale preserve their standard layout.
 */
@Composable
fun rememberIsCompactViewport(
    minWidth: Dp = SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT,
    minHeight: Dp = COMPACT_VIEWPORT_HEIGHT_BREAKPOINT,
): Boolean {
    val windowWidth = rememberWindowWidthDp()
    val windowHeight = rememberWindowHeightDp()
    val fontScale = currentEffectiveFontScale()
    return (windowWidth > 0.dp && windowWidth < minWidth) ||
        (windowHeight > 0.dp && windowHeight < minHeight) ||
        fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
}

/**
 * Height-sizing mode resolved for [ViewportBoundedSheetBody] based on the active
 * [AdaptiveSheetPresentation] and [LocalCompactChromeUnifiedScroll].
 */
enum class AdaptiveSheetBodyHeightMode {
    /** Trailing side sheet with unified scroll inactive: fill the full drawer height. */
    FILL_MAX_HEIGHT,

    /** Centered modal with unified scroll inactive: let `ThemedBottomSheet` bound via `centeredModalMaxHeightFor`. */
    UNBOUNDED_MODAL,

    /** Phone bottom sheet or compact unified-scroll fallback: clamp to `effectiveMaxHeight`. */
    BOUNDED_BOTTOM_SHEET,
}

/** Pure resolved height policy for [ViewportBoundedSheetBody]. */
data class AdaptiveSheetBodyHeightPolicy(
    val mode: AdaptiveSheetBodyHeightMode,
    val effectiveMaxHeight: Dp,
)

/**
 * Pure height-resolution helper for [ViewportBoundedSheetBody].
 *
 * - Returns [AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET] whenever [unifiedScroll] is active
 *   or [presentation] is [AdaptiveSheetPresentation.BOTTOM_SHEET], clamping height to
 *   `(windowHeight * maxViewportHeightFraction).coerceAtMost(maxHeight).coerceAtLeast(240.dp)`
 *   (or [maxHeight] when [windowHeight] is non-positive).
 * - Returns [AdaptiveSheetBodyHeightMode.FILL_MAX_HEIGHT] for
 *   [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET] when [unifiedScroll] is inactive.
 * - Returns [AdaptiveSheetBodyHeightMode.UNBOUNDED_MODAL] for
 *   [AdaptiveSheetPresentation.CENTERED_MODAL] when [unifiedScroll] is inactive so
 *   `ThemedBottomSheet` remains the single source of truth for modal height.
 */
fun resolveAdaptiveSheetBodyHeightPolicy(
    presentation: AdaptiveSheetPresentation,
    unifiedScroll: Boolean,
    windowHeight: Dp,
    maxHeight: Dp = 620.dp,
    maxViewportHeightFraction: Float = 0.85f,
): AdaptiveSheetBodyHeightPolicy {
    val boundedMaxHeight = if (windowHeight > 0.dp) {
        (windowHeight * maxViewportHeightFraction)
            .coerceAtMost(maxHeight)
            .coerceAtLeast(240.dp)
    } else {
        maxHeight
    }
    if (unifiedScroll) {
        return AdaptiveSheetBodyHeightPolicy(
            mode = AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET,
            effectiveMaxHeight = boundedMaxHeight,
        )
    }
    return when (presentation) {
        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> AdaptiveSheetBodyHeightPolicy(
            mode = AdaptiveSheetBodyHeightMode.FILL_MAX_HEIGHT,
            effectiveMaxHeight = Dp.Unspecified,
        )

        AdaptiveSheetPresentation.CENTERED_MODAL -> AdaptiveSheetBodyHeightPolicy(
            mode = AdaptiveSheetBodyHeightMode.UNBOUNDED_MODAL,
            effectiveMaxHeight = Dp.Unspecified,
        )

        AdaptiveSheetPresentation.BOTTOM_SHEET -> AdaptiveSheetBodyHeightPolicy(
            mode = AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET,
            effectiveMaxHeight = boundedMaxHeight,
        )
    }
}

/**
 * List-sizing mode resolved for scrollable lists and grids inside adaptive sheets.
 */
enum class AdaptiveSheetListSizingMode {
    /** Trailing side sheet: fill remaining vertical drawer height (`weight(1f)`). */
    FILL_WEIGHT,

    /** Centered modal: expand up to modal ceiling without forcing blank space (`weight(1f, fill = false)`). */
    WRAP_WEIGHT,

    /** Phone bottom sheet or unified scroll: apply bounded `heightIn` cap without unbounded `weight`. */
    BOUNDED_HEIGHT_CAP,
}

/**
 * Pure resolver mapping [presentation] and [unifiedScroll] to an [AdaptiveSheetListSizingMode].
 */
fun resolveAdaptiveSheetListSizingMode(
    presentation: AdaptiveSheetPresentation,
    unifiedScroll: Boolean,
): AdaptiveSheetListSizingMode {
    if (unifiedScroll) {
        return AdaptiveSheetListSizingMode.BOUNDED_HEIGHT_CAP
    }
    return when (presentation) {
        AdaptiveSheetPresentation.TRAILING_SIDE_SHEET -> AdaptiveSheetListSizingMode.FILL_WEIGHT
        AdaptiveSheetPresentation.CENTERED_MODAL -> AdaptiveSheetListSizingMode.WRAP_WEIGHT
        AdaptiveSheetPresentation.BOTTOM_SHEET -> AdaptiveSheetListSizingMode.BOUNDED_HEIGHT_CAP
    }
}

/**
 * Shared presentation-aware list-sizing helper for scrollable lists and grids inside adaptive
 * sheets.
 *
 * - Returns `weight(1f)` on [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET] when unified scroll is
 *   inactive so lists fill the full drawer height.
 * - Returns `weight(1f, fill = false)` on [AdaptiveSheetPresentation.CENTERED_MODAL] when unified
 *   scroll is inactive so lists expand up to `ThemedBottomSheet`'s modal ceiling.
 * - Returns a bounded `heightIn(min = phoneMinHeight, max = phoneMaxHeight)` cap on
 *   [AdaptiveSheetPresentation.BOTTOM_SHEET] or when [LocalCompactChromeUnifiedScroll] is active
 *   (optionally combining `weight(1f, fill = false)` on bottom sheets only when unified scroll is
 *   inactive so pinned footers remain visible on compact landscape viewports without crashing
 *   inside an ancestor `verticalScroll`).
 */
@Composable
fun Modifier.adaptiveSheetListHeight(
    columnScope: ColumnScope,
    phoneMaxHeight: Dp = 360.dp,
    phoneMinHeight: Dp = Dp.Unspecified,
    useWeightOnBottomSheet: Boolean = false,
): Modifier {
    val presentation = LocalAdaptiveSheetSpec.current.presentation
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    return when (resolveAdaptiveSheetListSizingMode(presentation, unifiedScroll)) {
        AdaptiveSheetListSizingMode.FILL_WEIGHT -> with(columnScope) {
            this@adaptiveSheetListHeight.weight(1f)
        }

        AdaptiveSheetListSizingMode.WRAP_WEIGHT -> with(columnScope) {
            this@adaptiveSheetListHeight.weight(1f, fill = false)
        }

        AdaptiveSheetListSizingMode.BOUNDED_HEIGHT_CAP -> {
            val bounded = this.heightIn(min = phoneMinHeight, max = phoneMaxHeight)
            if (useWeightOnBottomSheet && !unifiedScroll) {
                with(columnScope) {
                    this@adaptiveSheetListHeight
                        .weight(1f, fill = false)
                        .heightIn(min = phoneMinHeight, max = phoneMaxHeight)
                }
            } else {
                bounded
            }
        }
    }
}

/**
 * Pure height-fraction resolver for [Modifier.adaptiveSheetFillHeight].
 *
 * - Returns `1f` on [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET] and
 *   [AdaptiveSheetPresentation.CENTERED_MODAL].
 * - Returns `1f` on [AdaptiveSheetPresentation.BOTTOM_SHEET] whenever [isImeVisible] is `true`
 *   or [windowHeightDp] is a finite positive height strictly below [compactHeightThreshold]
 *   ([COMPACT_HEIGHT_MIN_DP]), so landscape phones and IME-open viewports never multiply the
 *   already-reduced post-IME sheet height by a fractional cap.
 * - Preserves [bottomSheetFraction] on non-compact portrait phone bottom sheets while the IME is
 *   closed.
 */
fun resolveAdaptiveSheetFillHeightFraction(
    presentation: AdaptiveSheetPresentation,
    bottomSheetFraction: Float,
    windowHeightDp: Dp,
    isImeVisible: Boolean,
    compactHeightThreshold: Dp = COMPACT_HEIGHT_MIN_DP.dp,
): Float = when (presentation) {
    AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
    AdaptiveSheetPresentation.CENTERED_MODAL,
    -> 1f

    AdaptiveSheetPresentation.BOTTOM_SHEET -> {
        val isCompactHeight = windowHeightDp.isSpecified &&
            windowHeightDp > 0.dp &&
            windowHeightDp < compactHeightThreshold
        if (isCompactHeight || isImeVisible) {
            1f
        } else {
            bottomSheetFraction
        }
    }
}

/**
 * Presentation-aware `fillMaxHeight` helper for full-height sheet shells (such as
 * `LanguagePickerSheet` and `AppearanceBottomSheet`). Uses full height (`1f`) on
 * [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET], [AdaptiveSheetPresentation.CENTERED_MODAL],
 * and on [AdaptiveSheetPresentation.BOTTOM_SHEET] whenever the viewport height is compact
 * (`< COMPACT_HEIGHT_MIN_DP`) or the soft keyboard (IME) is visible, while preserving
 * [bottomSheetFraction] on portrait phones with the IME closed.
 */
@Composable
fun Modifier.adaptiveSheetFillHeight(
    bottomSheetFraction: Float = 0.88f,
): Modifier {
    val presentation = LocalAdaptiveSheetSpec.current.presentation
    val windowHeightDp = rememberWindowHeightDp()
    val isImeVisible = rememberEffectiveImeVisible()
    val resolvedFraction = resolveAdaptiveSheetFillHeightFraction(
        presentation = presentation,
        bottomSheetFraction = bottomSheetFraction,
        windowHeightDp = windowHeightDp,
        isImeVisible = isImeVisible,
    )
    // Main's compact-viewport floor: below COMPACT_VIEWPORT_HEIGHT_BREAKPOINT a
    // bottom sheet grows to at least COMPACT_HEIGHT_SHEET_FRACTION even when the
    // resolver above preserves the caller's (smaller) portrait fraction.
    val effectiveFraction = if (
        presentation == AdaptiveSheetPresentation.BOTTOM_SHEET &&
        windowHeightDp > 0.dp && windowHeightDp < COMPACT_VIEWPORT_HEIGHT_BREAKPOINT
    ) {
        maxOf(resolvedFraction, COMPACT_HEIGHT_SHEET_FRACTION)
    } else {
        resolvedFraction
    }
    return this.fillMaxHeight(effectiveFraction)
}

/** Bottom-sheet height fraction floor on compact-height viewports. */
internal const val COMPACT_HEIGHT_SHEET_FRACTION: Float = 0.92f

/**
 * List-sizing mode resolved for scrollable lists inside `ThemedDialog` shells.
 */
enum class AdaptiveDialogListSizingMode {
    /** Unified scroll inactive: expand up to `ThemedDialog`'s `adaptiveDialogSpec.maxHeight` (`weight(1f, fill = false)`). */
    WRAP_WEIGHT,

    /** Unified scroll active: omit `weight` and optionally apply a bounded `heightIn` cap for raw lazy lists. */
    UNIFIED_SCROLL_SAFE,
}

/**
 * Pure resolver mapping [unifiedScroll] to an [AdaptiveDialogListSizingMode].
 */
fun resolveAdaptiveDialogListSizingMode(
    unifiedScroll: Boolean,
): AdaptiveDialogListSizingMode = if (unifiedScroll) {
    AdaptiveDialogListSizingMode.UNIFIED_SCROLL_SAFE
} else {
    AdaptiveDialogListSizingMode.WRAP_WEIGHT
}

/**
 * Shared presentation-aware list-sizing helper for scrollable lists inside `ThemedDialog`
 * (`scrollableBody = false`).
 *
 * `ThemedDialog` enforces `adaptiveDialogSpec.maxHeight` on the outer dialog frame and reserves
 * space for pinned header and footer actions:
 * - When [LocalCompactChromeUnifiedScroll] is inactive, applies `weight(1f, fill = false)` so
 *   lists expand up to `adaptiveDialogSpec.maxHeight` on tablets while wrapping naturally when
 *   short and keeping pinned headers and footers visible on phones.
 * - When [LocalCompactChromeUnifiedScroll] is active (short landscape viewports where
 *   `ThemedDialog` wraps header, body, and footer in a single `verticalScroll`), omits `weight`
 *   and applies `heightIn(min = unifiedScrollMinHeight, max = unifiedScrollMaxHeight)` when
 *   [boundHeightInUnifiedScroll] is `true` (safe for raw `LazyColumn`), or leaves the modifier
 *   unmodified when [boundHeightInUnifiedScroll] is `false` (for `CompactChromeAdaptiveList`,
 *   which already switches to a non-lazy `Column` under unified scroll).
 */
@Composable
fun Modifier.adaptiveDialogListHeight(
    columnScope: ColumnScope,
    unifiedScrollMaxHeight: Dp = 360.dp,
    unifiedScrollMinHeight: Dp = Dp.Unspecified,
    boundHeightInUnifiedScroll: Boolean = true,
): Modifier {
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    return when (resolveAdaptiveDialogListSizingMode(unifiedScroll)) {
        AdaptiveDialogListSizingMode.WRAP_WEIGHT -> with(columnScope) {
            this@adaptiveDialogListHeight.weight(1f, fill = false)
        }

        AdaptiveDialogListSizingMode.UNIFIED_SCROLL_SAFE -> if (boundHeightInUnifiedScroll) {
            this.heightIn(min = unifiedScrollMinHeight, max = unifiedScrollMaxHeight)
        } else {
            this
        }
    }
}

/**
 * Pure viewport-proportional maximum height resolver for `ThemedToolPanel` lists, floating
 * overlays, dropdown menus, and scrollable `Column` bodies.
 *
 * Scales [windowHeight] by [viewportFraction] (clamped to `[0f, 1f]`), clamps the result within
 * `[minHeight, maxHeight]` while never exceeding [windowHeight] on compact landscape or IME-open
 * viewports, and falls back to [fallbackMaxHeight] when [windowHeight] is non-positive or
 * unspecified.
 */
fun resolveAdaptiveViewportMaxHeight(
    windowHeight: Dp,
    viewportFraction: Float = 0.55f,
    minHeight: Dp = 140.dp,
    maxHeight: Dp = Dp.Unspecified,
    fallbackMaxHeight: Dp = 360.dp,
): Dp {
    if (!windowHeight.isSpecified || windowHeight <= 0.dp || windowHeight == Dp.Infinity) {
        return fallbackMaxHeight
    }
    val safeFraction = if (viewportFraction.isFinite()) {
        viewportFraction.coerceIn(0f, 1f)
    } else {
        0.55f
    }
    val proportional = (windowHeight.value * safeFraction).dp
    val upperBound = if (maxHeight.isSpecified) {
        maxHeight.coerceAtMost(windowHeight)
    } else {
        windowHeight
    }
    val lowerBound = if (minHeight.isSpecified) {
        minHeight.coerceAtLeast(0.dp).coerceAtMost(upperBound)
    } else {
        0.dp
    }
    return proportional.coerceIn(lowerBound, upperBound)
}

/**
 * Resolves a viewport-proportional maximum height using [rememberWindowHeightDp] with a
 * [LocalWindowLayoutClass] fallback so floating panels, overlays, dropdown menus, and scrollable
 * `Column` bodies scale cleanly from compact landscape phones (`360dp`) to tablets (`800dp+`).
 */
@Composable
fun rememberAdaptiveViewportMaxHeight(
    viewportFraction: Float = 0.55f,
    minHeight: Dp = 140.dp,
    maxHeight: Dp = Dp.Unspecified,
    fallbackMaxHeight: Dp = 360.dp,
): Dp {
    val windowHeight = rememberWindowHeightDp()
    val ambientLayout = LocalWindowLayoutClass.current
    val effectiveWindowHeight = when {
        windowHeight > 0.dp -> windowHeight
        ambientLayout != WindowLayoutClass.DEFAULT && ambientLayout.heightDp > 0f -> ambientLayout.heightDp.dp
        else -> 0.dp
    }
    return resolveAdaptiveViewportMaxHeight(
        windowHeight = effectiveWindowHeight,
        viewportFraction = viewportFraction,
        minHeight = minHeight,
        maxHeight = maxHeight,
        fallbackMaxHeight = fallbackMaxHeight,
    )
}

/**
 * Viewport-proportional `heightIn` modifier for `ThemedToolPanel` bodies, floating overlays,
 * dropdown menus, and scrollable `Column` containers. Clamps [minHeight] so it never exceeds the
 * resolved maximum height on short viewports.
 */
@Composable
fun Modifier.adaptiveViewportMaxHeight(
    viewportFraction: Float = 0.55f,
    minHeight: Dp = Dp.Unspecified,
    minCapFloor: Dp = 140.dp,
    maxHeight: Dp = Dp.Unspecified,
    fallbackMaxHeight: Dp = 360.dp,
): Modifier {
    val resolvedMax = rememberAdaptiveViewportMaxHeight(
        viewportFraction = viewportFraction,
        minHeight = minCapFloor,
        maxHeight = maxHeight,
        fallbackMaxHeight = fallbackMaxHeight,
    )
    val resolvedMin = if (minHeight.isSpecified) {
        minHeight.coerceAtMost(resolvedMax)
    } else {
        Dp.Unspecified
    }
    return this.heightIn(min = resolvedMin, max = resolvedMax)
}

/**
 * Presentation- and viewport-aware height helper for scrollable lists inside `ThemedToolPanel`.
 *
 * - When [LocalCompactChromeUnifiedScroll] is active, omits `weight` (avoiding infinite-height
 *   crashes inside an ancestor `verticalScroll`) and applies [adaptiveViewportMaxHeight].
 * - When unified scroll is inactive and [columnScope] is provided, combines `weight(1f, fill = false)`
 *   with [adaptiveViewportMaxHeight] so the list expands on tablets while keeping pinned panel
 *   headers and footers visible on compact viewports.
 */
@Composable
fun Modifier.adaptivePanelListHeight(
    columnScope: ColumnScope? = null,
    viewportFraction: Float = 0.60f,
    minCapFloor: Dp = 140.dp,
    maxHeight: Dp = Dp.Unspecified,
    fallbackMaxHeight: Dp = 360.dp,
): Modifier {
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val base = if (!unifiedScroll && columnScope != null) {
        with(columnScope) {
            this@adaptivePanelListHeight.weight(1f, fill = false)
        }
    } else {
        this
    }
    return base.adaptiveViewportMaxHeight(
        viewportFraction = viewportFraction,
        minCapFloor = minCapFloor,
        maxHeight = maxHeight,
        fallbackMaxHeight = fallbackMaxHeight,
    )
}

/**
 * Shared presentation-aware sheet body primitive.
 *
 * - In [AdaptiveSheetPresentation.TRAILING_SIDE_SHEET] (with unified scroll inactive), fills the
 *   available vertical drawer height (`fillMaxHeight()`) and passes `weight(1f)` to [body].
 * - In [AdaptiveSheetPresentation.CENTERED_MODAL] (with unified scroll inactive), omits the phone
 *   height clamp so `ThemedBottomSheet` controls the modal ceiling via `centeredModalMaxHeightFor`,
 *   and passes `weight(1f, fill = false)` to [body].
 * - In [AdaptiveSheetPresentation.BOTTOM_SHEET] or when [LocalCompactChromeUnifiedScroll] is
 *   active, bounds the body height to `(windowHeight * maxViewportHeightFraction).coerceAtMost(maxHeight).coerceAtLeast(240.dp)`
 *   so scrollable lists always receive positive height on compact viewports without clipping
 *   headers or crashing inside an ancestor `verticalScroll`.
 */
@Composable
fun ViewportBoundedSheetBody(
    modifier: Modifier = Modifier,
    maxHeight: Dp = 620.dp,
    maxViewportHeightFraction: Float = 0.85f,
    horizontalPadding: Dp = 16.dp,
    verticalSpacing: Dp = 0.dp,
    header: @Composable ColumnScope.() -> Unit,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.(listModifier: Modifier) -> Unit,
) {
    val windowHeight = rememberWindowHeightDp()
    val presentation = LocalAdaptiveSheetSpec.current.presentation
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val policy = resolveAdaptiveSheetBodyHeightPolicy(
        presentation = presentation,
        unifiedScroll = unifiedScroll,
        windowHeight = windowHeight,
        maxHeight = maxHeight,
        maxViewportHeightFraction = maxViewportHeightFraction,
    )
    val heightModifier = when (policy.mode) {
        AdaptiveSheetBodyHeightMode.FILL_MAX_HEIGHT -> Modifier.fillMaxHeight()
        AdaptiveSheetBodyHeightMode.UNBOUNDED_MODAL -> Modifier
        AdaptiveSheetBodyHeightMode.BOUNDED_BOTTOM_SHEET -> Modifier.heightIn(max = policy.effectiveMaxHeight)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(heightModifier)
            .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.spacedBy(verticalSpacing),
    ) {
        header()
        val listModifier = when {
            unifiedScroll ->
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = policy.effectiveMaxHeight)

            policy.mode == AdaptiveSheetBodyHeightMode.FILL_MAX_HEIGHT ->
                Modifier
                    .fillMaxWidth()
                    .weight(1f)

            else ->
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
        }
        body(listModifier)
        footer?.invoke(this)
    }
}

/**
 * Shared compact-aware entity header / card row primitive.
 *
 * On standard viewports (`>= 360.dp`), renders [leading], [title] (`weight(1f)`), and [trailing]
 * in a single horizontal [Row], preserving existing layouts. Below
 * [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`), stacks [trailing] controls or metadata onto a
 * second row beneath [leading] + [title] so the title retains wide, readable space (`>= 160.dp`)
 * and all trailing buttons preserve `48.dp` touch targets and natural D-pad focus order.
 */
@Composable
fun AdaptiveCompactEntityHeader(
    modifier: Modifier = Modifier,
    isUltraCompact: Boolean = rememberIsUltraCompactWidth(),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    trailingSpacing: Dp = 0.dp,
    trailingHorizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(trailingSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    leading: (@Composable RowScope.() -> Unit)? = null,
    title: @Composable ColumnScope.() -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    // Pane-aware: a narrow pane (split-screen / foldable dual-pane sheet) stacks
    // trailing content even when the window itself is wide, so an uncapped
    // trailing slot can never starve the weighted title column to zero width.
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveUltraCompact =
            isUltraCompact || maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT
        if (!effectiveUltraCompact || trailing == null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = verticalAlignment,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                leading?.invoke(this)
                Column(modifier = Modifier.weight(1f)) {
                    title()
                }
                if (trailing != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = trailingHorizontalArrangement,
                    ) {
                        trailing()
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = verticalAlignment,
                    horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
                ) {
                    leading?.invoke(this)
                    Column(modifier = Modifier.weight(1f)) {
                        title()
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = trailingHorizontalArrangement,
                ) {
                    trailing()
                }
            }
        }
    }
}

private val NARROW_PANE_ACTION_PAIR_BREAKPOINT = 300.dp

/**
 * Shared compact-aware paired action row primitive.
 *
 * On standard viewports (`>= 360.dp`), places [primaryAction] and [secondaryAction] side-by-side
 * in an equal-width [Row] (`weight(1f)`). Below [SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT] (`360.dp`),
 * stacks them vertically at full width so button labels never clip while keeping `>= 48.dp` touch
 * targets and natural top-to-bottom D-pad focus order.
 */
@Composable
fun AdaptiveCompactActionRow(
    modifier: Modifier = Modifier,
    isUltraCompact: Boolean = rememberIsUltraCompactWidth(),
    spacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    primaryAction: @Composable (Modifier) -> Unit,
    secondaryAction: @Composable (Modifier) -> Unit,
) {
    // Pane-aware: stack paired buttons vertically when the pane is narrower than
    // SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT and either ultra-compact width or scaled font is active,
    // keeping standard 1.0x viewports and wide tabletop panes horizontal.
    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val effectiveUltraCompact =
            maxWidth < NARROW_PANE_ACTION_PAIR_BREAKPOINT ||
                (
                    maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT &&
                        (isUltraCompact || fontScale >= COMPACT_FONT_SCALE_BREAKPOINT)
                    )
        if (!effectiveUltraCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                primaryAction(Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
                secondaryAction(Modifier.weight(1f).defaultMinSize(minHeight = 48.dp))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                primaryAction(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp))
                secondaryAction(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp))
            }
        }
    }
}

/**
 * Pane-aware leading-media + text block. Keeps [leading] beside [content] on standard viewports,
 * and stacks [leading] above [content] on narrow scaled panes so titles retain full width.
 */
@Composable
fun AdaptiveCompactLeadingMediaRow(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.sectionSpacing,
    verticalSpacing: Dp = LocalLinkpointLook.current.densityTokens.listSpacing,
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    leading: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val fontScale = currentEffectiveFontScale()
    val currentLeading = rememberUpdatedState(leading)
    val currentContent = rememberUpdatedState(content)
    val focusController = remember { MovableFocusController(null) }
    val movableLeading = remember {
        movableContentOf {
            currentLeading.value()
        }
    }
    val movableContent = remember {
        movableContentOf<Modifier> { contentModifier ->
            Column(modifier = contentModifier) {
                currentContent.value(this)
            }
        }
    }
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .movableFocusPreserving(focusController),
    ) {
        val stackLeadingAbove =
            maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT &&
                fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
        focusController.onTransitionKey(stackLeadingAbove)
        if (stackLeadingAbove) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            ) {
                movableLeading()
                movableContent(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = verticalAlignment,
                horizontalArrangement = Arrangement.spacedBy(horizontalSpacing),
            ) {
                movableLeading()
                movableContent(Modifier.weight(1f))
            }
        }
    }
}

/**
 * Shared 3-slot (preview, divider, content) measurement policy that places the preview beside
 * content on standard viewports and stacks a full-width top preview banner above content on narrow
 * scaled panes so action buttons and titles never mid-word wrap.
 */
fun MeasureScope.measureAdaptivePreviewCard(
    measurables: List<Measurable>,
    constraints: Constraints,
    fontScale: Float,
    previewWidth: Dp = 96.dp,
    stackedPreviewHeight: Dp = 72.dp,
    minHorizontalHeight: Dp = 128.dp,
    dividerThickness: Dp = 1.dp,
): MeasureResult {
    val dividerThicknessPx = dividerThickness.roundToPx().coerceAtLeast(1)
    val previewWidthPx = previewWidth.roundToPx()
    val minHeightPx = minHorizontalHeight.roundToPx()
    val totalWidth = if (constraints.hasBoundedWidth) {
        constraints.maxWidth
    } else {
        maxOf(constraints.minWidth, previewWidthPx + dividerThicknessPx + 200.dp.roundToPx())
    }
    val stackPreviewAbove =
        totalWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT.roundToPx() &&
            fontScale >= COMPACT_FONT_SCALE_BREAKPOINT
    if (stackPreviewAbove) {
        val previewHeightPx = stackedPreviewHeight.roundToPx()
        val previewPlaceable = measurables[0].measure(Constraints.fixed(totalWidth, previewHeightPx))
        val dividerPlaceable = measurables[1].measure(Constraints.fixed(totalWidth, dividerThicknessPx))
        val contentPlaceable = measurables[2].measure(
            Constraints(
                minWidth = totalWidth,
                maxWidth = totalWidth,
                minHeight = 0,
                maxHeight = constraints.maxHeight,
            ),
        )
        val cardHeight = (previewHeightPx + dividerThicknessPx + contentPlaceable.height)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        return layout(totalWidth, cardHeight) {
            previewPlaceable.placeRelative(0, 0)
            dividerPlaceable.placeRelative(0, previewHeightPx)
            contentPlaceable.placeRelative(0, previewHeightPx + dividerThicknessPx)
        }
    }
    val contentWidthPx = (totalWidth - previewWidthPx - dividerThicknessPx).coerceAtLeast(0)
    val contentPlaceable = measurables[2].measure(
        Constraints(
            minWidth = contentWidthPx,
            maxWidth = contentWidthPx,
            minHeight = 0,
            maxHeight = constraints.maxHeight,
        ),
    )
    val cardHeight = maxOf(minHeightPx, contentPlaceable.height).coerceIn(
        constraints.minHeight,
        constraints.maxHeight,
    )
    val previewPlaceable = measurables[0].measure(Constraints.fixed(previewWidthPx, cardHeight))
    val dividerPlaceable = measurables[1].measure(Constraints.fixed(dividerThicknessPx, cardHeight))
    return layout(totalWidth, cardHeight) {
        previewPlaceable.placeRelative(0, 0)
        dividerPlaceable.placeRelative(previewWidthPx, 0)
        contentPlaceable.placeRelative(previewWidthPx + dividerWidthPx(dividerThicknessPx), 0)
    }
}

private fun dividerWidthPx(thicknessPx: Int): Int = thicknessPx
