package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.LocalNestedMovableFocusCoordinator
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import kotlin.math.roundToInt

/**
 * Resolved leading pane span in [Dp] when [FoldableTwoPaneScaffold] computes hinge-aligned
 * geometry in `BOOK` or `TABLETOP` posture, or `null` when using weighted fallback sizing.
 */
val LocalFoldableLeadingPaneSpanDp = compositionLocalOf<Dp?> { null }

/** Structural primary and secondary pane heights in dp for a vertically split `TABLETOP` or `PORTRAIT_STACKED` scaffold. */
data class SplitPaneHeightsDp(
    val primaryHeightDp: Float,
    val secondaryHeightDp: Float,
)

const val TRAILING_TABLETOP_BAR_HEIGHT_DP = 49f

/**
 * Per-pane [LocalShellOverlayInsets] routing computed by [resolveFoldableSplitOverlayInsets] for a
 * [FoldableTwoPaneScaffold] split layout.
 */
data class FoldableSplitOverlayInsets(
    val primaryOverlayInsets: PaddingValues,
    val secondaryOverlayInsets: PaddingValues,
    val trailingTabletopBarBottomPadding: Dp,
)

/**
 * Splits floating-shell [overlayInsets] into scoped insets for the primary pane, secondary pane,
 * and optional trailing tabletop bar so:
 * - In `TABLETOP` and `PORTRAIT_STACKED`, the top pane receives `0.dp` bottom inset whenever a
 *   secondary pane or trailing bar renders below it, and the trailing bar reserves bottom dock
 *   clearance so toggle controls remain reachable above floating docks.
 * - In `BOOK`, the trailing pane receives `0.dp` bottom inset when [leadingPaneBottomDockOnly] is
 *   `true`.
 * - Shared seam edges are zeroed on each side to prevent dead padding or double-counting.
 */
fun resolveFoldableSplitOverlayInsets(
    overlayInsets: PaddingValues,
    layoutDirection: LayoutDirection,
    splitMode: SplitCockpitMode,
    showSecondary: Boolean = true,
    swapPanesInTabletop: Boolean = false,
    leadingPaneBottomDockOnly: Boolean = false,
    hasTrailingTabletopBar: Boolean = false,
    stackVerticallyWhenCompact: Boolean = false,
    isOccludingHinge: Boolean = false,
): FoldableSplitOverlayInsets {
    val overlayStart = overlayInsets.calculateStartPadding(layoutDirection).coerceAtLeast(0.dp)
    val overlayTop = overlayInsets.calculateTopPadding().coerceAtLeast(0.dp)
    val overlayEnd = overlayInsets.calculateEndPadding(layoutDirection).coerceAtLeast(0.dp)
    val overlayBottom = overlayInsets.calculateBottomPadding().coerceAtLeast(0.dp)
    val fullOverlayInsets = PaddingValues(
        start = overlayStart,
        top = overlayTop,
        end = overlayEnd,
        bottom = overlayBottom,
    )
    val isVerticalStackedMode = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    val keepCollapsedSplitRouting =
        (splitMode == SplitCockpitMode.BOOK && isOccludingHinge) ||
            (splitMode == SplitCockpitMode.TABLETOP && (isOccludingHinge || hasTrailingTabletopBar)) ||
            (splitMode == SplitCockpitMode.PORTRAIT_STACKED && hasTrailingTabletopBar)
    if (!showSecondary && !keepCollapsedSplitRouting) {
        return FoldableSplitOverlayInsets(
            primaryOverlayInsets = fullOverlayInsets,
            secondaryOverlayInsets = PaddingValues(0.dp),
            trailingTabletopBarBottomPadding = 0.dp,
        )
    }

    if (isVerticalStackedMode) {
        val topPaneInsets = PaddingValues(
            start = overlayStart,
            top = overlayTop,
            end = overlayEnd,
            bottom = 0.dp,
        )
        if (!showSecondary) {
            return FoldableSplitOverlayInsets(
                primaryOverlayInsets = topPaneInsets,
                secondaryOverlayInsets = PaddingValues(0.dp),
                trailingTabletopBarBottomPadding = if (hasTrailingTabletopBar) overlayBottom else 0.dp,
            )
        }
        val bottomPaneInsets = PaddingValues(
            start = overlayStart,
            top = 0.dp,
            end = overlayEnd,
            bottom = if (hasTrailingTabletopBar) 0.dp else overlayBottom,
        )
        val trailingBarBottomPadding = if (hasTrailingTabletopBar) overlayBottom else 0.dp
        val swapped = splitMode == SplitCockpitMode.TABLETOP && swapPanesInTabletop
        return FoldableSplitOverlayInsets(
            primaryOverlayInsets = if (swapped) bottomPaneInsets else topPaneInsets,
            secondaryOverlayInsets = if (swapped) topPaneInsets else bottomPaneInsets,
            trailingTabletopBarBottomPadding = trailingBarBottomPadding,
        )
    }

    if (splitMode == SplitCockpitMode.NONE && stackVerticallyWhenCompact) {
        return FoldableSplitOverlayInsets(
            primaryOverlayInsets = PaddingValues(
                start = overlayStart,
                top = overlayTop,
                end = overlayEnd,
                bottom = 0.dp,
            ),
            secondaryOverlayInsets = PaddingValues(
                start = overlayStart,
                top = 0.dp,
                end = overlayEnd,
                bottom = overlayBottom,
            ),
            trailingTabletopBarBottomPadding = 0.dp,
        )
    }

    val leadingPaneOnlyBottomDock = leadingPaneBottomDockOnly && splitMode == SplitCockpitMode.BOOK
    return FoldableSplitOverlayInsets(
        primaryOverlayInsets = PaddingValues(
            start = overlayStart,
            top = overlayTop,
            end = 0.dp,
            bottom = overlayBottom,
        ),
        secondaryOverlayInsets = PaddingValues(
            start = 0.dp,
            top = 0.dp,
            end = overlayEnd,
            bottom = if (leadingPaneOnlyBottomDock) 0.dp else overlayBottom,
        ),
        trailingTabletopBarBottomPadding = 0.dp,
    )
}

/**
 * Computes structural primary and secondary pane heights in dp for a `PORTRAIT_STACKED` split from
 * the top-level [windowHeightDp], optional static [bottomChromeHeightDp], and configured pane
 * weights.
 *
 * Uses top-level window height and static bottom chrome rather than live
 * `BoxWithConstraints.maxHeight` or transient IME insets so soft-keyboard (IME) inset changes
 * never alter structural pane classification mid-edit.
 */
fun resolvePortraitStackedPaneHeightsDp(
    windowHeightDp: Float,
    containerOriginInWindowYDp: Float = 0f,
    primaryWeight: Float = 0.5f,
    secondaryWeight: Float = 0.5f,
    dividerHeightDp: Float = 1f,
    bottomChromeHeightDp: Float = 0f,
): SplitPaneHeightsDp {
    val safeWindowHeightDp = if (windowHeightDp.isFinite()) windowHeightDp.coerceAtLeast(0f) else 0f
    val safeOriginYDp = if (containerOriginInWindowYDp.isFinite()) {
        containerOriginInWindowYDp.coerceIn(0f, safeWindowHeightDp)
    } else {
        0f
    }
    val maxBottomChromeDp = (safeWindowHeightDp - safeOriginYDp).coerceAtLeast(0f)
    val safeBottomChromeDp = if (bottomChromeHeightDp.isFinite()) {
        bottomChromeHeightDp.coerceIn(0f, maxBottomChromeDp)
    } else {
        0f
    }
    val safeDividerDp = if (dividerHeightDp.isFinite()) dividerHeightDp.coerceAtLeast(0f) else 0f
    val availableDp = (safeWindowHeightDp - safeOriginYDp - safeBottomChromeDp - safeDividerDp).coerceAtLeast(0f)
    val safePrimaryWeight = if (primaryWeight.isFinite()) primaryWeight.coerceAtLeast(0f) else 0f
    val safeSecondaryWeight = if (secondaryWeight.isFinite()) secondaryWeight.coerceAtLeast(0f) else 0f
    val totalWeight = (safePrimaryWeight + safeSecondaryWeight).takeIf { it > 0f } ?: 1f
    return SplitPaneHeightsDp(
        primaryHeightDp = availableDp * (safePrimaryWeight / totalWeight),
        secondaryHeightDp = availableDp * (safeSecondaryWeight / totalWeight),
    )
}

/**
 * Resolved layout parameters for a `TABLETOP` split in [FoldableTwoPaneScaffold], separating
 * structural pre-IME hinge geometry from live IME-clamped leading height and trailing-bar
 * visibility.
 */
data class TabletopSplitLayout(
    val structuralGeometry: HingeSplitGeometry?,
    val effectiveLeadingSizePx: Float?,
    val effectiveHingeGapPx: Float,
    val showTrailingTabletopBar: Boolean,
    val relocateFocusedPaneAboveHinge: Boolean = false,
    val relocatedUpperPaneHeightPx: Float? = null,
)

private enum class ScaffoldFocusedPane {
    NONE,
    PRIMARY,
    SECONDARY,
}

/**
 * Computes the structural pre-IME container height in dp for a `TABLETOP` split from the
 * top-level [windowHeightDp], [containerOriginInWindowYDp], and static [bottomChromeHeightDp].
 */
fun resolveTabletopStructuralContainerHeightDp(
    windowHeightDp: Float,
    containerOriginInWindowYDp: Float = 0f,
    bottomChromeHeightDp: Float = 0f,
): Float {
    val safeWindowHeightDp = if (windowHeightDp.isFinite()) windowHeightDp.coerceAtLeast(0f) else 0f
    val safeOriginYDp = if (containerOriginInWindowYDp.isFinite()) {
        containerOriginInWindowYDp.coerceIn(0f, safeWindowHeightDp)
    } else {
        0f
    }
    val maxBottomChromeDp = (safeWindowHeightDp - safeOriginYDp).coerceAtLeast(0f)
    val safeBottomChromeDp = if (bottomChromeHeightDp.isFinite()) {
        bottomChromeHeightDp.coerceIn(0f, maxBottomChromeDp)
    } else {
        0f
    }
    return (safeWindowHeightDp - safeOriginYDp - safeBottomChromeDp).coerceAtLeast(0f)
}

/**
 * Resolves tabletop hinge geometry from structural pre-IME container height so soft-keyboard
 * shrinkage never shifts `posture_hinge_spacer` off the physical hinge or triggers
 * single-pane fallback when a valid structural hinge exists.
 *
 * Clips the physical leading pane and hinge to [liveContainerHeightPx] without moving the
 * hinge into visible primary content, and suppresses `trailingTabletopBar` when IME shrinkage
 * leaves limited height below it.
 */
fun resolveTabletopSplitLayout(
    posture: WindowPostureState,
    density: Float,
    containerOriginInWindowYPx: Float,
    liveContainerHeightPx: Float,
    structuralWindowHeightDp: Float,
    useWindowLayoutHeight: Boolean,
    bottomChromeHeightDp: Float = 0f,
    bottomOverlayHeightDp: Float = 0f,
    showSecondary: Boolean = true,
    hasTrailingTabletopBar: Boolean = false,
    minUsableImePaneHeightDp: Float = DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP,
): TabletopSplitLayout {
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val safeLiveHeightPx = if (liveContainerHeightPx.isFinite()) liveContainerHeightPx.coerceAtLeast(0f) else 0f
    val safeOriginYPx = if (containerOriginInWindowYPx.isFinite()) containerOriginInWindowYPx.coerceAtLeast(0f) else 0f
    val safeBottomOverlayDp = if (bottomOverlayHeightDp.isFinite()) bottomOverlayHeightDp.coerceAtLeast(0f) else 0f
    val structuralContainerHeightPx = if (useWindowLayoutHeight) {
        val originYDp = safeOriginYPx / safeDensity
        resolveTabletopStructuralContainerHeightDp(
            windowHeightDp = structuralWindowHeightDp,
            containerOriginInWindowYDp = originYDp,
            bottomChromeHeightDp = bottomChromeHeightDp,
        ) * safeDensity
    } else {
        safeLiveHeightPx
    }
    val minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP * safeDensity
    val minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP * safeDensity
    val structuralGeometry = posture.hingeBoundsPx?.let { bounds ->
        computeHingeSplitGeometry(
            containerOriginPx = safeOriginYPx,
            containerSizePx = structuralContainerHeightPx,
            hingeStartPx = bounds.top.toFloat(),
            hingeEndPx = bounds.bottom.toFloat(),
            minHingeGapPx = minHingeGapPx,
            minPaneSizePx = minPaneSizePx,
        )
    }
    val effectiveLeadingSizePx = structuralGeometry?.let { geometry ->
        if (safeLiveHeightPx > 0f) {
            geometry.leadingSizePx.coerceAtMost(safeLiveHeightPx)
        } else {
            geometry.leadingSizePx
        }
    }
    val baseHingeGapPx = structuralGeometry?.hingeGapPx ?: minHingeGapPx
    // A keyboard intersecting or completely covering the hinge clips its visible span;
    // reserving the full gap here would incorrectly move the divider above the fold.
    val effectiveHingeGapPx = if (safeLiveHeightPx > 0f) {
        baseHingeGapPx.coerceAtMost((safeLiveHeightPx - (effectiveLeadingSizePx ?: 0f)).coerceAtLeast(0f))
    } else {
        baseHingeGapPx
    }
    val isImeShrunk =
        useWindowLayoutHeight &&
            safeLiveHeightPx > 0f &&
            safeLiveHeightPx < structuralContainerHeightPx - 1f
    val liveBelowHingePx = if (effectiveLeadingSizePx != null) {
        (safeLiveHeightPx - effectiveLeadingSizePx - effectiveHingeGapPx).coerceAtLeast(0f)
    } else {
        0f
    }
    val minBelowHingeWithBarPx =
        (DEFAULT_MIN_PANE_SIZE_DP + TRAILING_TABLETOP_BAR_HEIGHT_DP + safeBottomOverlayDp) * safeDensity
    val suppressTrailingBarForIme =
        structuralGeometry != null &&
            showSecondary &&
            isImeShrunk &&
            liveBelowHingePx < minBelowHingeWithBarPx
    val safeMinImePaneDp = if (minUsableImePaneHeightDp.isFinite()) {
        minUsableImePaneHeightDp.coerceAtLeast(DEFAULT_MIN_PANE_SIZE_DP)
    } else {
        DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP
    }
    val minImeLowerPanePx = (safeMinImePaneDp + safeBottomOverlayDp) * safeDensity
    val relocateFocusedPaneAboveHinge =
        structuralGeometry != null &&
            showSecondary &&
            isImeShrunk &&
            liveBelowHingePx < minImeLowerPanePx
    val relocatedUpperPaneHeightPx = if (relocateFocusedPaneAboveHinge) {
        minOf(structuralGeometry.leadingSizePx, safeLiveHeightPx).coerceAtLeast(0f)
    } else {
        null
    }
    return TabletopSplitLayout(
        structuralGeometry = structuralGeometry,
        effectiveLeadingSizePx = effectiveLeadingSizePx,
        effectiveHingeGapPx = effectiveHingeGapPx,
        showTrailingTabletopBar = hasTrailingTabletopBar && !suppressTrailingBarForIme && !relocateFocusedPaneAboveHinge,
        relocateFocusedPaneAboveHinge = relocateFocusedPaneAboveHinge,
        relocatedUpperPaneHeightPx = relocatedUpperPaneHeightPx,
    )
}

/**
 * Computes structural primary and secondary pane heights in dp for a `TABLETOP` split from the
 * top-level [windowHeightDp], [posture] hinge geometry, optional static [bottomChromeHeightDp],
 * and fallback weights.
 *
 * Uses top-level window height, hinge bounds, and static navigation chrome rather than live
 * `BoxWithConstraints.maxHeight` or transient IME insets so soft-keyboard changes never alter
 * structural pane classification.
 */
fun resolveTabletopPaneHeightsDp(
    windowHeightDp: Float,
    posture: WindowPostureState,
    density: Float,
    containerOriginInWindowYDp: Float = 0f,
    primaryWeight: Float = 0.5f,
    secondaryWeight: Float = 0.5f,
    swapPanesInTabletop: Boolean = false,
    bottomChromeHeightDp: Float = 0f,
): SplitPaneHeightsDp {
    val safeWindowHeightDp = if (windowHeightDp.isFinite()) windowHeightDp.coerceAtLeast(0f) else 0f
    val safeOriginYDp = if (containerOriginInWindowYDp.isFinite()) {
        containerOriginInWindowYDp.coerceIn(0f, safeWindowHeightDp)
    } else {
        0f
    }
    val structuralContainerHeightDp = resolveTabletopStructuralContainerHeightDp(
        windowHeightDp = safeWindowHeightDp,
        containerOriginInWindowYDp = safeOriginYDp,
        bottomChromeHeightDp = bottomChromeHeightDp,
    )
    val safeDensity = if (density.isFinite() && density > 0f) density else 1f
    val geometry = posture.hingeBoundsPx?.let { bounds ->
        computeHingeSplitGeometry(
            containerOriginPx = safeOriginYDp * safeDensity,
            containerSizePx = structuralContainerHeightDp * safeDensity,
            hingeStartPx = bounds.top.toFloat(),
            hingeEndPx = bounds.bottom.toFloat(),
            minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP * safeDensity,
            minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP * safeDensity,
        )
    }
    val topHeightDp: Float
    val bottomHeightDp: Float
    if (geometry != null) {
        topHeightDp = geometry.leadingSizePx / safeDensity
        bottomHeightDp = geometry.trailingSizePx / safeDensity
    } else {
        val availableDp = (structuralContainerHeightDp - DEFAULT_MIN_CREASE_GAP_DP).coerceAtLeast(0f)
        val safePrimaryWeight = if (primaryWeight.isFinite()) primaryWeight.coerceAtLeast(0f) else 0f
        val safeSecondaryWeight = if (secondaryWeight.isFinite()) secondaryWeight.coerceAtLeast(0f) else 0f
        val totalWeight = (safePrimaryWeight + safeSecondaryWeight).takeIf { it > 0f } ?: 1f
        topHeightDp = availableDp * (safePrimaryWeight / totalWeight)
        bottomHeightDp = availableDp * (safeSecondaryWeight / totalWeight)
    }
    return if (swapPanesInTabletop) {
        SplitPaneHeightsDp(
            primaryHeightDp = bottomHeightDp,
            secondaryHeightDp = topHeightDp,
        )
    } else {
        SplitPaneHeightsDp(
            primaryHeightDp = topHeightDp,
            secondaryHeightDp = bottomHeightDp,
        )
    }
}

@Composable
private fun resolveTabletopBottomInsetsModifier(
    isRelocatingBottomAboveHinge: Boolean,
    bottomConsumedSeamSides: WindowInsetsSides,
): Modifier = if (isRelocatingBottomAboveHinge) {
    Modifier
        .safeAreaChromePadding(WindowInsetsSides.Top)
        .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
} else {
    Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(bottomConsumedSeamSides))
}

/**
 * Shared foldable-aware two-pane scaffold that centralizes [computeHingeSplitGeometry],
 * `posture_hinge_spacer` rendering, and [movableContentOf] slot preservation across
 * `TABLETOP`, `BOOK`, `PORTRAIT_STACKED`, `WIDE_HORIZONTAL`, compact vertical stack (`NONE` with
 * [stackVerticallyWhenCompact]), and single-pane (`NONE` / collapsed secondary) layouts.
 *
 * Both [primaryContent] and [secondaryContent] are wrapped in [movableContentOf] backed by
 * [rememberUpdatedState] so remembered UI state (scroll positions, open menus, active tabs,
 * focus) survives posture transitions while callbacks and state inputs stay up to date.
 */
private data class FoldableScaffoldContainerTransitionKey(
    val splitMode: SplitCockpitMode,
    val shouldEnterSplitBranch: Boolean,
    val showSecondary: Boolean,
    val stackVerticallyWhenCompact: Boolean,
    val isSinglePaneFallback: Boolean,
    val hasTrailingHorizontalRail: Boolean,
    val swapPanesInTabletop: Boolean,
)

private data class FoldableScaffoldLayoutPrereqs(
    val shouldEnterSplitBranch: Boolean,
    val tabletopStructuralWindowHeightDp: Float,
    val precomputedTabletopLayout: TabletopSplitLayout?,
    val tabletopFallbackToSinglePane: Boolean,
    val bookMinGapDp: Float,
    val precomputedBookGeometry: HingeSplitGeometry?,
    val bookFallbackToSinglePane: Boolean,
    val isSecondaryMounted: Boolean,
    val containerTransitionKey: FoldableScaffoldContainerTransitionKey,
)

private fun resolveFoldableScaffoldLayoutPrereqs(
    splitMode: SplitCockpitMode,
    posture: WindowPostureState,
    density: androidx.compose.ui.unit.Density,
    parentLayoutClass: WindowLayoutClass,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    bottomChromeHeightDp: Dp,
    overlayBottomDp: Dp,
    showSecondary: Boolean,
    stackVerticallyWhenCompact: Boolean,
    swapPanesInTabletop: Boolean,
    fallbackToSinglePaneInTabletopWithoutHinge: Boolean,
    fallbackToSinglePaneInBookWithoutHinge: Boolean,
    hasTrailingHorizontalRail: Boolean,
    hasTrailingTabletopBar: Boolean,
): FoldableScaffoldLayoutPrereqs {
    val keepCollapsedHingeSplit = posture.isOccluding && posture.hingeBoundsPx != null
    val shouldEnterSplitBranch =
        showSecondary ||
            (splitMode == SplitCockpitMode.BOOK && keepCollapsedHingeSplit) ||
            (splitMode == SplitCockpitMode.TABLETOP && (keepCollapsedHingeSplit || hasTrailingTabletopBar)) ||
            (splitMode == SplitCockpitMode.PORTRAIT_STACKED && hasTrailingTabletopBar)
    val useWindowLayoutHeight = parentLayoutClass != WindowLayoutClass.DEFAULT
    val tabletopStructuralWindowHeightDp =
        if (!useWindowLayoutHeight && containerHeightPx > 0f) {
            with(density) { containerHeightPx.toDp().value }
        } else {
            parentLayoutClass.heightDp
        }
    val precomputedTabletopLayout = if (shouldEnterSplitBranch && splitMode == SplitCockpitMode.TABLETOP) {
        resolveTabletopSplitLayout(
            posture = posture,
            density = density.density,
            containerOriginInWindowYPx = containerOriginInWindow.y,
            liveContainerHeightPx = containerHeightPx,
            structuralWindowHeightDp = tabletopStructuralWindowHeightDp,
            useWindowLayoutHeight = useWindowLayoutHeight,
            bottomChromeHeightDp = bottomChromeHeightDp.value,
            bottomOverlayHeightDp = overlayBottomDp.value,
            showSecondary = showSecondary,
            hasTrailingTabletopBar = hasTrailingTabletopBar,
        )
    } else {
        null
    }
    val tabletopFallbackToSinglePane = precomputedTabletopLayout != null &&
        precomputedTabletopLayout.structuralGeometry == null &&
        (fallbackToSinglePaneInTabletopWithoutHinge || (!showSecondary && !hasTrailingTabletopBar))
    val bookMinGapDp = if (shouldEnterSplitBranch && splitMode == SplitCockpitMode.BOOK) {
        resolveMinHingeGapDp(posture)
    } else {
        0f
    }
    val precomputedBookGeometry = if (shouldEnterSplitBranch && splitMode == SplitCockpitMode.BOOK) {
        posture.hingeBoundsPx?.let { bounds ->
            with(density) {
                computeHingeSplitGeometry(
                    containerOriginPx = containerOriginInWindow.x,
                    containerSizePx = containerWidthPx,
                    hingeStartPx = bounds.left.toFloat(),
                    hingeEndPx = bounds.right.toFloat(),
                    minHingeGapPx = bookMinGapDp.dp.toPx(),
                    minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP.dp.toPx(),
                )
            }
        }
    } else {
        null
    }
    val bookFallbackToSinglePane = shouldEnterSplitBranch &&
        splitMode == SplitCockpitMode.BOOK &&
        precomputedBookGeometry == null &&
        (!showSecondary || fallbackToSinglePaneInBookWithoutHinge)
    val isSinglePaneFallback = !shouldEnterSplitBranch || tabletopFallbackToSinglePane || bookFallbackToSinglePane
    val isSecondaryMounted = !isSinglePaneFallback && showSecondary
    val containerTransitionKey = FoldableScaffoldContainerTransitionKey(
        splitMode = splitMode,
        shouldEnterSplitBranch = shouldEnterSplitBranch,
        showSecondary = showSecondary,
        stackVerticallyWhenCompact = stackVerticallyWhenCompact,
        isSinglePaneFallback = isSinglePaneFallback,
        hasTrailingHorizontalRail = hasTrailingHorizontalRail,
        swapPanesInTabletop = swapPanesInTabletop,
    )
    return FoldableScaffoldLayoutPrereqs(
        shouldEnterSplitBranch = shouldEnterSplitBranch,
        tabletopStructuralWindowHeightDp = tabletopStructuralWindowHeightDp,
        precomputedTabletopLayout = precomputedTabletopLayout,
        tabletopFallbackToSinglePane = tabletopFallbackToSinglePane,
        bookMinGapDp = bookMinGapDp,
        precomputedBookGeometry = precomputedBookGeometry,
        bookFallbackToSinglePane = bookFallbackToSinglePane,
        isSecondaryMounted = isSecondaryMounted,
        containerTransitionKey = containerTransitionKey,
    )
}

private class FoldableScaffoldFocusState(
    val primaryFocusController: app.linkpoint.viewer.ui.components.MovableFocusController?,
    val secondaryFocusController: app.linkpoint.viewer.ui.components.MovableFocusController?,
    val effectivePrimaryHasFocus: Boolean,
    val effectiveSecondaryHasFocus: Boolean,
    val onPrimaryFocusChange: (Boolean) -> Unit,
    val onSecondaryFocusChange: (Boolean) -> Unit,
)

@Composable
private fun rememberFoldableScaffoldFocusState(
    containerTransitionKey: FoldableScaffoldContainerTransitionKey,
    isSecondaryMounted: Boolean,
    onPrimaryFocusChanged: ((Boolean) -> Unit)?,
    onSecondaryFocusChanged: ((Boolean) -> Unit)?,
    onLatchFocusedPane: (ScaffoldFocusedPane) -> Unit,
): FoldableScaffoldFocusState {
    val primaryFocusController = rememberMovableFocusController(containerTransitionKey)
    val secondaryFocusController = rememberMovableFocusController(
        if (isSecondaryMounted) containerTransitionKey else null,
    )
    var primaryHasFocus by remember { mutableStateOf(false) }
    var secondaryHasFocus by remember { mutableStateOf(false) }

    LaunchedEffect(primaryFocusController, primaryFocusController?.restoreFocusPending) {
        val controller = primaryFocusController
        if (controller != null && !controller.restoreFocusPending && !controller.isCurrentlyFocused) {
            primaryHasFocus = false
            controller.hasFocus = false
        }
    }
    LaunchedEffect(secondaryFocusController, secondaryFocusController?.restoreFocusPending, isSecondaryMounted) {
        val controller = secondaryFocusController
        if (!isSecondaryMounted) {
            secondaryHasFocus = false
        } else if (controller != null && !controller.restoreFocusPending && !controller.isCurrentlyFocused) {
            secondaryHasFocus = false
            controller.hasFocus = false
        }
    }

    val effectivePrimaryHasFocus = primaryHasFocus ||
        (primaryFocusController?.let { it.restoreFocusPending && it.hasFocus } == true)
    val effectiveSecondaryHasFocus = isSecondaryMounted && (
        secondaryHasFocus ||
            (secondaryFocusController?.let { it.restoreFocusPending && it.hasFocus } == true)
        )
    SideEffect {
        onPrimaryFocusChanged?.invoke(effectivePrimaryHasFocus)
        onSecondaryFocusChanged?.invoke(effectiveSecondaryHasFocus)
    }

    val parentNestedFocusCoordinator = LocalNestedMovableFocusCoordinator.current
    val hasPendingInnerRestore =
        primaryFocusController?.restoreFocusPending == true ||
            secondaryFocusController?.restoreFocusPending == true
    DisposableEffect(parentNestedFocusCoordinator, hasPendingInnerRestore) {
        if (parentNestedFocusCoordinator != null && hasPendingInnerRestore) {
            parentNestedFocusCoordinator.activeInnerRestoreCount++
            onDispose {
                parentNestedFocusCoordinator.activeInnerRestoreCount =
                    (parentNestedFocusCoordinator.activeInnerRestoreCount - 1).coerceAtLeast(0)
            }
        } else {
            onDispose { }
        }
    }

    return FoldableScaffoldFocusState(
        primaryFocusController = primaryFocusController,
        secondaryFocusController = secondaryFocusController,
        effectivePrimaryHasFocus = effectivePrimaryHasFocus,
        effectiveSecondaryHasFocus = effectiveSecondaryHasFocus,
        onPrimaryFocusChange = { hasFocus ->
            val keepingFocusDuringRestore =
                primaryFocusController != null && primaryFocusController.restoreFocusPending && primaryFocusController.hasFocus
            val effective = hasFocus || keepingFocusDuringRestore
            primaryHasFocus = effective
            if (effective) onLatchFocusedPane(ScaffoldFocusedPane.PRIMARY)
        },
        onSecondaryFocusChange = { hasFocus ->
            val keepingFocusDuringRestore =
                secondaryFocusController != null && secondaryFocusController.restoreFocusPending && secondaryFocusController.hasFocus
            val effective = hasFocus || keepingFocusDuringRestore
            secondaryHasFocus = effective
            if (effective) onLatchFocusedPane(ScaffoldFocusedPane.SECONDARY)
        },
    )
}

@Composable
private fun FoldableSinglePaneSlot(
    modifier: Modifier,
    shellOverlayInsets: PaddingValues,
    layoutDirection: LayoutDirection,
    swapPanesInTabletop: Boolean,
    leadingPaneBottomDockOnly: Boolean,
    stackVerticallyWhenCompact: Boolean,
    showDividerBeforeTrailingRailWhenSinglePane: Boolean,
    verticalDividerColor: Color,
    trailingHorizontalRail: (@Composable () -> Unit)?,
    movablePrimary: @Composable (Modifier) -> Unit,
) {
    val singlePaneInsets = resolveFoldableSplitOverlayInsets(
        overlayInsets = shellOverlayInsets,
        layoutDirection = layoutDirection,
        splitMode = SplitCockpitMode.NONE,
        showSecondary = false,
        swapPanesInTabletop = swapPanesInTabletop,
        leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
        hasTrailingTabletopBar = false,
        stackVerticallyWhenCompact = stackVerticallyWhenCompact,
    )
    CompositionLocalProvider(
        LocalFoldableLeadingPaneSpanDp provides null,
        LocalShellOverlayInsets provides singlePaneInsets.primaryOverlayInsets,
    ) {
        if (trailingHorizontalRail != null) {
            Row(modifier = modifier.fillMaxSize()) {
                movablePrimary(Modifier.weight(1f).fillMaxHeight())
                if (showDividerBeforeTrailingRailWhenSinglePane) {
                    ThemedVerticalDivider(color = verticalDividerColor)
                }
                trailingHorizontalRail()
            }
        } else {
            Box(modifier = modifier.fillMaxSize()) {
                movablePrimary(Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
fun FoldableTwoPaneScaffold(
    splitMode: SplitCockpitMode,
    posture: WindowPostureState,
    containerOriginInWindow: Offset,
    containerWidthPx: Float,
    containerHeightPx: Float,
    modifier: Modifier = Modifier,
    showSecondary: Boolean = true,
    primaryWeight: Float = 0.5f,
    secondaryWeight: Float = 0.5f,
    structuralPrimaryWeight: Float = primaryWeight,
    structuralSecondaryWeight: Float = secondaryWeight,
    tabletopFallbackPrimaryWeight: Float = primaryWeight,
    tabletopFallbackSecondaryWeight: Float = secondaryWeight,
    bookFallbackPrimaryWeight: Float = primaryWeight,
    bookFallbackSecondaryWeight: Float = secondaryWeight,
    swapPanesInTabletop: Boolean = false,
    fallbackToSinglePaneInTabletopWithoutHinge: Boolean = false,
    fallbackToSinglePaneInBookWithoutHinge: Boolean = false,
    horizontalHingeDividerColor: Color = Color.Unspecified,
    verticalHingeDividerColor: Color = Color.Unspecified,
    verticalDividerColor: Color = Color.Unspecified,
    hingeSpacerColor: Color = Color.Unspecified,
    hingeSpacerModifier: Modifier = Modifier,
    tabletopHingeCenterContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingHorizontalRail: (@Composable () -> Unit)? = null,
    trailingTabletopBar: (@Composable () -> Unit)? = null,
    showDividerBeforeTrailingRailWhenSinglePane: Boolean = true,
    stackVerticallyWhenCompact: Boolean = false,
    compactVerticalSpacing: Dp = 0.dp,
    bottomChromeHeightDp: Dp = LocalShellBottomChromeHeightDp.current,
    wideHorizontalSecondaryWidthDp: Dp? = null,
    onPrimaryFocusChanged: ((Boolean) -> Unit)? = null,
    onSecondaryFocusChanged: ((Boolean) -> Unit)? = null,
    primaryContent: @Composable (Modifier) -> Unit,
    secondaryContent: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val leadingPaneBottomDockOnly = LocalShellLeadingPaneBottomDock.current
    val parentLayoutClass = LocalWindowLayoutClass.current
    val resolvedHingeSpacerColor = if (hingeSpacerColor != Color.Unspecified) {
        hingeSpacerColor
    } else {
        MaterialTheme.colorScheme.background
    }
    val overlayBottomDp = shellOverlayInsets.calculateBottomPadding().coerceAtLeast(0.dp)
    val layoutPrereqs = resolveFoldableScaffoldLayoutPrereqs(
        splitMode = splitMode,
        posture = posture,
        density = density,
        parentLayoutClass = parentLayoutClass,
        containerOriginInWindow = containerOriginInWindow,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        bottomChromeHeightDp = bottomChromeHeightDp,
        overlayBottomDp = overlayBottomDp,
        showSecondary = showSecondary,
        stackVerticallyWhenCompact = stackVerticallyWhenCompact,
        swapPanesInTabletop = swapPanesInTabletop,
        fallbackToSinglePaneInTabletopWithoutHinge = fallbackToSinglePaneInTabletopWithoutHinge,
        fallbackToSinglePaneInBookWithoutHinge = fallbackToSinglePaneInBookWithoutHinge,
        hasTrailingHorizontalRail = trailingHorizontalRail != null,
        hasTrailingTabletopBar = trailingTabletopBar != null,
    )
    val shouldEnterSplitBranch = layoutPrereqs.shouldEnterSplitBranch
    val tabletopStructuralWindowHeightDp = layoutPrereqs.tabletopStructuralWindowHeightDp
    val precomputedTabletopLayout = layoutPrereqs.precomputedTabletopLayout
    val tabletopFallbackToSinglePane = layoutPrereqs.tabletopFallbackToSinglePane
    val bookMinGapDp = layoutPrereqs.bookMinGapDp
    val precomputedBookGeometry = layoutPrereqs.precomputedBookGeometry
    val bookFallbackToSinglePane = layoutPrereqs.bookFallbackToSinglePane

    var latchedTabletopFocusedPane by remember { mutableStateOf(ScaffoldFocusedPane.NONE) }
    val focusState = rememberFoldableScaffoldFocusState(
        containerTransitionKey = layoutPrereqs.containerTransitionKey,
        isSecondaryMounted = layoutPrereqs.isSecondaryMounted,
        onPrimaryFocusChanged = onPrimaryFocusChanged,
        onSecondaryFocusChanged = onSecondaryFocusChanged,
        onLatchFocusedPane = { latchedTabletopFocusedPane = it },
    )
    val effectivePrimaryHasFocus = focusState.effectivePrimaryHasFocus
    val effectiveSecondaryHasFocus = focusState.effectiveSecondaryHasFocus
    val currentFocusState = rememberUpdatedState(focusState)
    val currentPrimaryContent = rememberUpdatedState(primaryContent)
    val currentSecondaryContent = rememberUpdatedState(secondaryContent)

    val movablePrimary = remember {
        movableContentOf<Modifier> { paneModifier ->
            currentPrimaryContent.value(
                paneModifier
                    .onFocusChanged { currentFocusState.value.onPrimaryFocusChange(it.hasFocus) }
                    .movableFocusPreserving(currentFocusState.value.primaryFocusController),
            )
        }
    }
    val movableSecondary = remember {
        movableContentOf<Modifier> { paneModifier ->
            currentSecondaryContent.value(
                paneModifier
                    .onFocusChanged { currentFocusState.value.onSecondaryFocusChange(it.hasFocus) }
                    .movableFocusPreserving(currentFocusState.value.secondaryFocusController),
            )
        }
    }

    val renderSinglePane: @Composable () -> Unit = {
        FoldableSinglePaneSlot(
            modifier = modifier,
            shellOverlayInsets = shellOverlayInsets,
            layoutDirection = layoutDirection,
            swapPanesInTabletop = swapPanesInTabletop,
            leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
            stackVerticallyWhenCompact = stackVerticallyWhenCompact,
            showDividerBeforeTrailingRailWhenSinglePane = showDividerBeforeTrailingRailWhenSinglePane,
            verticalDividerColor = verticalDividerColor,
            trailingHorizontalRail = trailingHorizontalRail,
            movablePrimary = movablePrimary,
        )
    }

    if (!shouldEnterSplitBranch) {
        renderSinglePane()
        return
    }

    when (splitMode) {
        SplitCockpitMode.TABLETOP -> {
            val structuralWindowHeightDp = tabletopStructuralWindowHeightDp
            val tabletopLayout = requireNotNull(precomputedTabletopLayout)
            val geometry = tabletopLayout.structuralGeometry
            if (tabletopFallbackToSinglePane) {
                renderSinglePane()
                return
            }
            val currentFocusedPane = when {
                effectiveSecondaryHasFocus -> ScaffoldFocusedPane.SECONDARY
                effectivePrimaryHasFocus -> ScaffoldFocusedPane.PRIMARY
                else -> ScaffoldFocusedPane.NONE
            }
            LaunchedEffect(tabletopLayout.relocateFocusedPaneAboveHinge, showSecondary, currentFocusedPane) {
                if (!showSecondary ||
                    (!tabletopLayout.relocateFocusedPaneAboveHinge && currentFocusedPane == ScaffoldFocusedPane.NONE)
                ) {
                    latchedTabletopFocusedPane = ScaffoldFocusedPane.NONE
                }
            }
            val imeVisible = rememberImeVisible()
            val isAutoCollapsedForIme =
                tabletopLayout.relocateFocusedPaneAboveHinge &&
                    imeVisible &&
                    currentFocusedPane == ScaffoldFocusedPane.NONE &&
                    latchedTabletopFocusedPane == ScaffoldFocusedPane.NONE &&
                    tabletopLayout.relocatedUpperPaneHeightPx != null
            val activeTabletopFocusedPane = when {
                currentFocusedPane != ScaffoldFocusedPane.NONE -> currentFocusedPane

                tabletopLayout.relocateFocusedPaneAboveHinge && latchedTabletopFocusedPane != ScaffoldFocusedPane.NONE ->
                    latchedTabletopFocusedPane

                isAutoCollapsedForIme -> ScaffoldFocusedPane.PRIMARY

                else -> ScaffoldFocusedPane.NONE
            }
            val isRelocatingFocusedPaneAboveHinge =
                tabletopLayout.relocateFocusedPaneAboveHinge &&
                    activeTabletopFocusedPane != ScaffoldFocusedPane.NONE &&
                    tabletopLayout.relocatedUpperPaneHeightPx != null
            val showTrailingBar =
                tabletopLayout.showTrailingTabletopBar &&
                    trailingTabletopBar != null &&
                    !isRelocatingFocusedPaneAboveHinge
            val pinCollapsedToHinge = !showSecondary && posture.isOccluding && geometry != null
            val isSplitSpanActive = showSecondary || pinCollapsedToHinge
            val routedOverlayInsets = resolveFoldableSplitOverlayInsets(
                overlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
                splitMode = splitMode,
                showSecondary = showSecondary,
                swapPanesInTabletop = swapPanesInTabletop,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                hasTrailingTabletopBar = showTrailingBar,
                stackVerticallyWhenCompact = stackVerticallyWhenCompact,
                isOccludingHinge = pinCollapsedToHinge,
            )
            val structuralLeadingSizeDp = geometry?.let { with(density) { it.leadingSizePx.toDp() } }
            val effectiveLeadingSizeDp = tabletopLayout.effectiveLeadingSizePx?.let { with(density) { it.toDp() } }
            val hingeGapDp = with(density) { tabletopLayout.effectiveHingeGapPx.toDp() }
            val containerOriginYDp = with(density) { containerOriginInWindow.y.toDp().value }
            val paneHeights = if (isSplitSpanActive) {
                resolveTabletopPaneHeightsDp(
                    windowHeightDp = structuralWindowHeightDp,
                    posture = posture,
                    density = density.density,
                    containerOriginInWindowYDp = containerOriginYDp,
                    primaryWeight = tabletopFallbackPrimaryWeight,
                    secondaryWeight = tabletopFallbackSecondaryWeight,
                    swapPanesInTabletop = swapPanesInTabletop,
                    bottomChromeHeightDp = bottomChromeHeightDp.value,
                )
            } else {
                null
            }
            val topLayoutClass = if (paneHeights != null) {
                val topHeightDp = if (swapPanesInTabletop) {
                    paneHeights.secondaryHeightDp
                } else {
                    paneHeights.primaryHeightDp
                }
                parentLayoutClass.copy(heightDp = topHeightDp)
            } else {
                parentLayoutClass
            }
            val bottomLayoutClass = if (paneHeights != null) {
                val bottomHeightDp = if (swapPanesInTabletop) {
                    paneHeights.primaryHeightDp
                } else {
                    paneHeights.secondaryHeightDp
                }
                parentLayoutClass.copy(heightDp = bottomHeightDp)
            } else {
                parentLayoutClass
            }
            val topSlot = if (showSecondary && swapPanesInTabletop) movableSecondary else movablePrimary
            val bottomSlot = if (swapPanesInTabletop) movablePrimary else movableSecondary
            val topOverlayInsets = if (showSecondary && swapPanesInTabletop) {
                routedOverlayInsets.secondaryOverlayInsets
            } else {
                routedOverlayInsets.primaryOverlayInsets
            }
            val bottomOverlayInsets = if (swapPanesInTabletop) {
                routedOverlayInsets.primaryOverlayInsets
            } else {
                routedOverlayInsets.secondaryOverlayInsets
            }
            val consumeTopSeamBottom = isSplitSpanActive || showTrailingBar
            val bottomConsumedSeamSides = if (showTrailingBar) {
                WindowInsetsSides.Top + WindowInsetsSides.Bottom
            } else {
                WindowInsetsSides.Top
            }

            val topSlotIsPrimary = !(showSecondary && swapPanesInTabletop)
            val focusedIsTopSlot = if (topSlotIsPrimary) {
                activeTabletopFocusedPane == ScaffoldFocusedPane.PRIMARY
            } else {
                activeTabletopFocusedPane == ScaffoldFocusedPane.SECONDARY
            }
            val providedLeadingSpanDp = if (isSplitSpanActive) structuralLeadingSizeDp else null
            val topInsetsModifier = if (consumeTopSeamBottom || isRelocatingFocusedPaneAboveHinge) {
                Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            } else {
                Modifier
            }
            // Apply and consume top safe-area chrome padding when relocating the bottom pane above the hinge.
            val bottomInsetsModifier = resolveTabletopBottomInsetsModifier(
                isRelocatingBottomAboveHinge = isRelocatingFocusedPaneAboveHinge && !focusedIsTopSlot,
                bottomConsumedSeamSides = bottomConsumedSeamSides,
            )
            val effectiveBottomLayoutClass = if (isRelocatingFocusedPaneAboveHinge && !focusedIsTopSlot) {
                topLayoutClass
            } else {
                bottomLayoutClass
            }
            val effectiveBottomLeadingSpanDp = if (isRelocatingFocusedPaneAboveHinge && !focusedIsTopSlot) {
                structuralLeadingSizeDp
            } else {
                LocalFoldableLeadingPaneSpanDp.current
            }
            val effectiveBottomOverlayInsets = if (isRelocatingFocusedPaneAboveHinge && !focusedIsTopSlot) {
                topOverlayInsets
            } else {
                bottomOverlayInsets
            }

            // Use a single Layout so topSlot and bottomSlot stay at stable composition positions
            // when promoting the focused pane above the hinge — preventing FocusTargetNode
            // detachment, IME disconnection, or DisposableEffect teardown on either slot.
            Layout(
                modifier = modifier.fillMaxSize(),
                content = {
                    if (!(isAutoCollapsedForIme && !focusedIsTopSlot)) {
                        CompositionLocalProvider(
                            LocalFoldableLeadingPaneSpanDp provides providedLeadingSpanDp,
                            LocalWindowLayoutClass provides topLayoutClass,
                            LocalShellOverlayInsets provides topOverlayInsets,
                        ) {
                            Box(
                                modifier = Modifier
                                    .layoutId("tabletop_top")
                                    .then(topInsetsModifier),
                            ) {
                                topSlot(Modifier.fillMaxSize())
                            }
                        }
                    }
                    if (showSecondary && !(isAutoCollapsedForIme && focusedIsTopSlot)) {
                        CompositionLocalProvider(
                            LocalFoldableLeadingPaneSpanDp provides effectiveBottomLeadingSpanDp,
                            LocalWindowLayoutClass provides effectiveBottomLayoutClass,
                            LocalShellOverlayInsets provides effectiveBottomOverlayInsets,
                        ) {
                            Box(
                                modifier = Modifier
                                    .layoutId("tabletop_bottom")
                                    .then(bottomInsetsModifier),
                            ) {
                                bottomSlot(Modifier.fillMaxSize())
                            }
                        }
                    }
                    if (isSplitSpanActive && !isRelocatingFocusedPaneAboveHinge && hingeGapDp > 0.dp) {
                        Box(
                            modifier = Modifier
                                .layoutId("tabletop_hinge")
                                .background(resolvedHingeSpacerColor)
                                .then(hingeSpacerModifier)
                                .testTag("posture_hinge_spacer"),
                        ) {
                            ThemedHorizontalDivider(
                                color = horizontalHingeDividerColor,
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                            tabletopHingeCenterContent?.invoke(this)
                            ThemedHorizontalDivider(
                                color = horizontalHingeDividerColor,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                    if (showTrailingBar) {
                        Column(
                            modifier = Modifier
                                .layoutId("tabletop_trailing_bar")
                                .fillMaxWidth(),
                        ) {
                            ThemedHorizontalDivider()
                            CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                                trailingTabletopBar()
                            }
                            if (routedOverlayInsets.trailingTabletopBarBottomPadding > 0.dp) {
                                Spacer(Modifier.height(routedOverlayInsets.trailingTabletopBarBottomPadding))
                            }
                        }
                    }
                },
            ) { measurables, constraints ->
                val width = constraints.maxWidth
                val totalHeight = constraints.maxHeight
                val topMeasurable = measurables.firstOrNull { it.layoutId == "tabletop_top" }
                val bottomMeasurable = measurables.firstOrNull { it.layoutId == "tabletop_bottom" }
                val hingeMeasurable = measurables.firstOrNull { it.layoutId == "tabletop_hinge" }
                val trailingBarMeasurable = measurables.firstOrNull { it.layoutId == "tabletop_trailing_bar" }

                if (isRelocatingFocusedPaneAboveHinge) {
                    val upperHeightPx = requireNotNull(tabletopLayout.relocatedUpperPaneHeightPx)
                        .roundToInt()
                        .coerceIn(0, totalHeight)
                    val focusedMeasurable = if (focusedIsTopSlot) topMeasurable else bottomMeasurable
                    val focusedPlaceable = focusedMeasurable?.measure(
                        Constraints.fixed(width, upperHeightPx),
                    )
                    layout(width, totalHeight) {
                        focusedPlaceable?.placeRelative(0, 0)
                    }
                } else {
                    val trailingBarPlaceable = trailingBarMeasurable?.measure(
                        Constraints(
                            minWidth = width,
                            maxWidth = width,
                            minHeight = 0,
                            maxHeight = totalHeight,
                        ),
                    )
                    val trailingBarHeight = trailingBarPlaceable?.height ?: 0
                    val hingeHeightTarget = if (hingeMeasurable != null) {
                        hingeGapDp.roundToPx().coerceIn(0, (totalHeight - trailingBarHeight).coerceAtLeast(0))
                    } else {
                        0
                    }
                    val hingePlaceable = hingeMeasurable?.measure(
                        Constraints.fixed(width, hingeHeightTarget),
                    )
                    val hingeHeight = hingePlaceable?.height ?: 0
                    val availableForPanes = (totalHeight - trailingBarHeight - hingeHeight).coerceAtLeast(0)

                    val topHeight: Int
                    val bottomHeight: Int
                    when {
                        !showSecondary && !pinCollapsedToHinge -> {
                            topHeight = availableForPanes
                            bottomHeight = 0
                        }

                        effectiveLeadingSizeDp != null -> {
                            topHeight = effectiveLeadingSizeDp.roundToPx().coerceIn(0, availableForPanes)
                            bottomHeight = if (showSecondary) {
                                (availableForPanes - topHeight).coerceAtLeast(0)
                            } else {
                                0
                            }
                        }

                        else -> {
                            val safePrimaryW = tabletopFallbackPrimaryWeight.coerceAtLeast(0f)
                            val safeSecondaryW = tabletopFallbackSecondaryWeight.coerceAtLeast(0f)
                            val totalW = (safePrimaryW + safeSecondaryW).takeIf { it > 0f } ?: 1f
                            topHeight = (availableForPanes * (safePrimaryW / totalW))
                                .roundToInt()
                                .coerceIn(0, availableForPanes)
                            bottomHeight = (availableForPanes - topHeight).coerceAtLeast(0)
                        }
                    }
                    val topPlaceable = topMeasurable?.measure(Constraints.fixed(width, topHeight))
                    val bottomPlaceable = bottomMeasurable?.measure(Constraints.fixed(width, bottomHeight))

                    layout(width, totalHeight) {
                        topPlaceable?.placeRelative(0, 0)
                        hingePlaceable?.placeRelative(0, topHeight)
                        bottomPlaceable?.placeRelative(0, topHeight + hingeHeight)
                        trailingBarPlaceable?.placeRelative(0, totalHeight - trailingBarHeight)
                    }
                }
            }
        }

        SplitCockpitMode.BOOK -> {
            val minGapDp = bookMinGapDp
            val geometry = precomputedBookGeometry
            if (bookFallbackToSinglePane) {
                renderSinglePane()
                return
            }
            val routedOverlayInsets = resolveFoldableSplitOverlayInsets(
                overlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
                splitMode = splitMode,
                showSecondary = showSecondary,
                swapPanesInTabletop = swapPanesInTabletop,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                hasTrailingTabletopBar = false,
                stackVerticallyWhenCompact = stackVerticallyWhenCompact,
                isOccludingHinge = posture.isOccluding && geometry != null,
            )
            val directionalGeometry = geometry?.resolveForLayoutDirection(layoutDirection)
            val leadingSizeDp = directionalGeometry?.let { with(density) { it.startSizePx.toDp() } }
            val hingeGapDp = with(density) {
                directionalGeometry?.hingeGapPx?.toDp() ?: minGapDp.dp
            }
            Row(modifier = modifier.fillMaxSize()) {
                val leadingModifier = (
                    if (leadingSizeDp != null) {
                        Modifier
                            .width(leadingSizeDp)
                            .fillMaxHeight()
                    } else {
                        Modifier
                            .weight(bookFallbackPrimaryWeight)
                            .fillMaxHeight()
                    }
                    ).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                val trailingModifier = (
                    if (leadingSizeDp != null) {
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    } else {
                        Modifier
                            .weight(bookFallbackSecondaryWeight)
                            .fillMaxHeight()
                    }
                    ).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                CompositionLocalProvider(
                    LocalFoldableLeadingPaneSpanDp provides leadingSizeDp,
                    LocalShellOverlayInsets provides routedOverlayInsets.primaryOverlayInsets,
                ) {
                    Box(modifier = leadingModifier) {
                        movablePrimary(Modifier.fillMaxSize())
                    }
                }
                Box(
                    modifier = Modifier
                        .width(hingeGapDp)
                        .fillMaxHeight()
                        .background(resolvedHingeSpacerColor)
                        .then(hingeSpacerModifier)
                        .testTag("posture_hinge_spacer"),
                ) {
                    ThemedVerticalDivider(
                        color = verticalHingeDividerColor,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                    ThemedVerticalDivider(
                        color = verticalHingeDividerColor,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
                CompositionLocalProvider(LocalShellOverlayInsets provides routedOverlayInsets.secondaryOverlayInsets) {
                    Box(modifier = trailingModifier) {
                        if (showSecondary) {
                            movableSecondary(Modifier.fillMaxSize())
                        }
                    }
                }
                if (!showSecondary && trailingHorizontalRail != null && showDividerBeforeTrailingRailWhenSinglePane) {
                    ThemedVerticalDivider(color = verticalDividerColor)
                }
                trailingHorizontalRail?.invoke()
            }
        }

        SplitCockpitMode.PORTRAIT_STACKED -> {
            val showTrailingBar = trailingTabletopBar != null
            val routedOverlayInsets = resolveFoldableSplitOverlayInsets(
                overlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
                splitMode = splitMode,
                showSecondary = showSecondary,
                swapPanesInTabletop = swapPanesInTabletop,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                hasTrailingTabletopBar = showTrailingBar,
                stackVerticallyWhenCompact = stackVerticallyWhenCompact,
            )
            val parentLayoutClass = LocalWindowLayoutClass.current
            val structuralWindowHeightDp =
                if (parentLayoutClass == WindowLayoutClass.DEFAULT && containerHeightPx > 0f) {
                    with(density) { containerHeightPx.toDp().value }
                } else {
                    parentLayoutClass.heightDp
                }
            val containerOriginYDp = with(density) { containerOriginInWindow.y.toDp().value }
            val effectiveBottomChromeDp =
                bottomChromeHeightDp.value.coerceAtLeast(0f) +
                    if (showTrailingBar) TRAILING_TABLETOP_BAR_HEIGHT_DP else 0f
            val paneHeights = if (showSecondary) {
                resolvePortraitStackedPaneHeightsDp(
                    windowHeightDp = structuralWindowHeightDp,
                    containerOriginInWindowYDp = containerOriginYDp,
                    primaryWeight = structuralPrimaryWeight,
                    secondaryWeight = structuralSecondaryWeight,
                    bottomChromeHeightDp = effectiveBottomChromeDp,
                )
            } else {
                null
            }
            val topLayoutClass = if (paneHeights != null) {
                parentLayoutClass.copy(heightDp = paneHeights.primaryHeightDp)
            } else {
                parentLayoutClass
            }
            val bottomLayoutClass = if (paneHeights != null) {
                parentLayoutClass.copy(heightDp = paneHeights.secondaryHeightDp)
            } else {
                parentLayoutClass
            }
            val consumeTopSeamBottom = showSecondary || showTrailingBar
            val bottomConsumedSeamSides = if (showTrailingBar) {
                WindowInsetsSides.Top + WindowInsetsSides.Bottom
            } else {
                WindowInsetsSides.Top
            }
            Column(modifier = modifier.fillMaxSize()) {
                val topModifier = (
                    if (!showSecondary) {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(primaryWeight)
                    }
                    ).then(
                    if (consumeTopSeamBottom) {
                        Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    } else {
                        Modifier
                    },
                )
                CompositionLocalProvider(
                    LocalFoldableLeadingPaneSpanDp provides null,
                    LocalWindowLayoutClass provides topLayoutClass,
                    LocalShellOverlayInsets provides routedOverlayInsets.primaryOverlayInsets,
                ) {
                    Box(modifier = topModifier) {
                        movablePrimary(Modifier.fillMaxSize())
                    }
                }
                if (showSecondary) {
                    ThemedHorizontalDivider()
                    CompositionLocalProvider(
                        LocalWindowLayoutClass provides bottomLayoutClass,
                        LocalShellOverlayInsets provides routedOverlayInsets.secondaryOverlayInsets,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(secondaryWeight)
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(bottomConsumedSeamSides)),
                        ) {
                            movableSecondary(Modifier.fillMaxSize())
                        }
                    }
                }
                if (showTrailingBar) {
                    ThemedHorizontalDivider()
                    CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                        trailingTabletopBar()
                    }
                    if (routedOverlayInsets.trailingTabletopBarBottomPadding > 0.dp) {
                        Spacer(Modifier.height(routedOverlayInsets.trailingTabletopBarBottomPadding))
                    }
                }
            }
        }

        SplitCockpitMode.NONE -> {
            val routedOverlayInsets = resolveFoldableSplitOverlayInsets(
                overlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
                splitMode = splitMode,
                showSecondary = showSecondary,
                swapPanesInTabletop = swapPanesInTabletop,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                hasTrailingTabletopBar = false,
                stackVerticallyWhenCompact = stackVerticallyWhenCompact,
            )
            if (stackVerticallyWhenCompact) {
                Column(modifier = modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalShellOverlayInsets provides routedOverlayInsets.primaryOverlayInsets) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                        ) {
                            movablePrimary(Modifier.fillMaxWidth())
                        }
                    }
                    if (compactVerticalSpacing > 0.dp) {
                        Spacer(Modifier.height(compactVerticalSpacing))
                    }
                    CompositionLocalProvider(LocalShellOverlayInsets provides routedOverlayInsets.secondaryOverlayInsets) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                        ) {
                            movableSecondary(Modifier.fillMaxSize())
                        }
                    }
                }
            } else {
                Row(modifier = modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalShellOverlayInsets provides routedOverlayInsets.primaryOverlayInsets) {
                        Box(
                            modifier = Modifier
                                .weight(primaryWeight)
                                .fillMaxHeight()
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End)),
                        ) {
                            movablePrimary(Modifier.fillMaxSize())
                        }
                    }
                    ThemedVerticalDivider(color = verticalDividerColor)
                    CompositionLocalProvider(LocalShellOverlayInsets provides routedOverlayInsets.secondaryOverlayInsets) {
                        Box(
                            modifier = Modifier
                                .weight(secondaryWeight)
                                .fillMaxHeight()
                                .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
                        ) {
                            movableSecondary(Modifier.fillMaxSize())
                        }
                    }
                    trailingHorizontalRail?.invoke()
                }
            }
        }

        SplitCockpitMode.WIDE_HORIZONTAL,
        SplitCockpitMode.DESKTOP_FLOATERS,
        -> {
            val routedOverlayInsets = resolveFoldableSplitOverlayInsets(
                overlayInsets = shellOverlayInsets,
                layoutDirection = layoutDirection,
                splitMode = splitMode,
                showSecondary = showSecondary,
                swapPanesInTabletop = swapPanesInTabletop,
                leadingPaneBottomDockOnly = leadingPaneBottomDockOnly,
                hasTrailingTabletopBar = false,
                stackVerticallyWhenCompact = stackVerticallyWhenCompact,
            )
            FlatHorizontalTwoPaneRow(
                modifier = modifier,
                splitMode = splitMode,
                primaryWeight = primaryWeight,
                secondaryWeight = secondaryWeight,
                wideHorizontalSecondaryWidthDp = wideHorizontalSecondaryWidthDp,
                primaryOverlayInsets = routedOverlayInsets.primaryOverlayInsets,
                secondaryOverlayInsets = routedOverlayInsets.secondaryOverlayInsets,
                verticalDividerColor = verticalDividerColor,
                movablePrimary = movablePrimary,
                movableSecondary = movableSecondary,
                trailingHorizontalRail = trailingHorizontalRail,
            )
        }
    }
}

@Composable
private fun FlatHorizontalTwoPaneRow(
    modifier: Modifier,
    splitMode: SplitCockpitMode,
    primaryWeight: Float,
    secondaryWeight: Float,
    wideHorizontalSecondaryWidthDp: Dp?,
    primaryOverlayInsets: PaddingValues,
    secondaryOverlayInsets: PaddingValues,
    verticalDividerColor: Color,
    movablePrimary: @Composable (Modifier) -> Unit,
    movableSecondary: @Composable (Modifier) -> Unit,
    trailingHorizontalRail: (@Composable () -> Unit)?,
) {
    val boundedSecondaryWidth = wideHorizontalSecondaryWidthDp?.takeIf {
        splitMode == SplitCockpitMode.WIDE_HORIZONTAL && it.value.isFinite() && it > 0.dp
    }
    Row(modifier = modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalShellOverlayInsets provides primaryOverlayInsets) {
            Box(
                modifier = Modifier
                    .weight(if (boundedSecondaryWidth != null) 1f else primaryWeight)
                    .fillMaxHeight()
                    .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End)),
            ) {
                movablePrimary(Modifier.fillMaxSize())
            }
        }
        ThemedVerticalDivider(color = verticalDividerColor)
        CompositionLocalProvider(LocalShellOverlayInsets provides secondaryOverlayInsets) {
            Box(
                modifier = if (boundedSecondaryWidth != null) {
                    Modifier
                        .width(boundedSecondaryWidth)
                        .fillMaxHeight()
                        .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                } else {
                    Modifier
                        .weight(secondaryWeight)
                        .fillMaxHeight()
                        .consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
                },
            ) {
                movableSecondary(Modifier.fillMaxSize())
            }
        }
        trailingHorizontalRail?.invoke()
    }
}
