package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider

/**
 * Resolved leading pane span in [Dp] when [FoldableTwoPaneScaffold] computes hinge-aligned
 * geometry in `BOOK` or `TABLETOP` posture, or `null` when using weighted fallback sizing.
 */
internal val LocalFoldableLeadingPaneSpanDp = compositionLocalOf<Dp?> { null }

/** Structural primary and secondary pane heights in dp for a vertically split `TABLETOP` or `PORTRAIT_STACKED` scaffold. */
internal data class SplitPaneHeightsDp(
    val primaryHeightDp: Float,
    val secondaryHeightDp: Float,
)

internal const val TRAILING_TABLETOP_BAR_HEIGHT_DP = 49f

/**
 * Computes structural primary and secondary pane heights in dp for a `PORTRAIT_STACKED` split from
 * the top-level [windowHeightDp], optional static [bottomChromeHeightDp], and configured pane
 * weights.
 *
 * Uses top-level window height and static bottom chrome rather than live
 * `BoxWithConstraints.maxHeight` or transient IME insets so soft-keyboard (IME) inset changes
 * never alter structural pane classification mid-edit.
 */
internal fun resolvePortraitStackedPaneHeightsDp(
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
 * Computes structural primary and secondary pane heights in dp for a `TABLETOP` split from the
 * top-level [windowHeightDp], [posture] hinge geometry, optional static [bottomChromeHeightDp],
 * and fallback weights.
 *
 * Uses top-level window height, hinge bounds, and static navigation chrome rather than live
 * `BoxWithConstraints.maxHeight` or transient IME insets so soft-keyboard changes never alter
 * structural pane classification.
 */
internal fun resolveTabletopPaneHeightsDp(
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
    val maxBottomChromeDp = (safeWindowHeightDp - safeOriginYDp).coerceAtLeast(0f)
    val safeBottomChromeDp = if (bottomChromeHeightDp.isFinite()) {
        bottomChromeHeightDp.coerceIn(0f, maxBottomChromeDp)
    } else {
        0f
    }
    val structuralContainerHeightDp = (safeWindowHeightDp - safeOriginYDp - safeBottomChromeDp).coerceAtLeast(0f)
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
@Composable
internal fun FoldableTwoPaneScaffold(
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
    horizontalHingeDividerColor: Color = Color.Unspecified,
    verticalHingeDividerColor: Color = Color.Unspecified,
    verticalDividerColor: Color = Color.Unspecified,
    hingeSpacerModifier: Modifier = Modifier,
    tabletopHingeCenterContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingHorizontalRail: (@Composable () -> Unit)? = null,
    trailingTabletopBar: (@Composable () -> Unit)? = null,
    showDividerBeforeTrailingRailWhenSinglePane: Boolean = true,
    stackVerticallyWhenCompact: Boolean = false,
    compactVerticalSpacing: Dp = 0.dp,
    bottomChromeHeightDp: Dp = 0.dp,
    primaryContent: @Composable (Modifier) -> Unit,
    secondaryContent: @Composable (Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val currentPrimaryContent = rememberUpdatedState(primaryContent)
    val currentSecondaryContent = rememberUpdatedState(secondaryContent)

    val movablePrimary = remember {
        movableContentOf<Modifier> { paneModifier ->
            currentPrimaryContent.value(paneModifier)
        }
    }
    val movableSecondary = remember {
        movableContentOf<Modifier> { paneModifier ->
            currentSecondaryContent.value(paneModifier)
        }
    }

    val renderSinglePane: @Composable () -> Unit = {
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

    val isVerticalStackedMode = splitMode == SplitCockpitMode.TABLETOP || splitMode == SplitCockpitMode.PORTRAIT_STACKED
    if (!showSecondary && (!isVerticalStackedMode || trailingTabletopBar == null)) {
        renderSinglePane()
        return
    }

    when (splitMode) {
        SplitCockpitMode.TABLETOP -> {
            val hingeBounds = posture.hingeBoundsPx
            val geometry = hingeBounds?.let { bounds ->
                with(density) {
                    computeHingeSplitGeometry(
                        containerOriginPx = containerOriginInWindow.y,
                        containerSizePx = containerHeightPx,
                        hingeStartPx = bounds.top.toFloat(),
                        hingeEndPx = bounds.bottom.toFloat(),
                        minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP.dp.toPx(),
                        minPaneSizePx = DEFAULT_MIN_PANE_SIZE_DP.dp.toPx(),
                    )
                }
            }
            if (geometry == null && fallbackToSinglePaneInTabletopWithoutHinge) {
                renderSinglePane()
                return
            }
            val leadingSizeDp = geometry?.let { with(density) { it.leadingSizePx.toDp() } }
            val hingeGapDp = with(density) {
                geometry?.hingeGapPx?.toDp() ?: DEFAULT_MIN_CREASE_GAP_DP.dp
            }
            val parentLayoutClass = LocalWindowLayoutClass.current
            val structuralWindowHeightDp =
                if (parentLayoutClass == WindowLayoutClass.DEFAULT && containerHeightPx > 0f) {
                    with(density) { containerHeightPx.toDp().value }
                } else {
                    parentLayoutClass.heightDp
                }
            val containerOriginYDp = with(density) { containerOriginInWindow.y.toDp().value }
            val paneHeights = if (showSecondary) {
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

            Column(modifier = modifier.fillMaxSize()) {
                val topModifier = when {
                    !showSecondary ->
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)

                    leadingSizeDp != null ->
                        Modifier
                            .fillMaxWidth()
                            .height(leadingSizeDp)

                    else ->
                        Modifier
                            .fillMaxWidth()
                            .weight(tabletopFallbackPrimaryWeight)
                }
                val bottomModifier = if (leadingSizeDp != null) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                } else {
                    Modifier
                        .weight(tabletopFallbackSecondaryWeight)
                        .fillMaxWidth()
                }
                val providedLeadingSpanDp = if (showSecondary) leadingSizeDp else null
                CompositionLocalProvider(
                    LocalFoldableLeadingPaneSpanDp provides providedLeadingSpanDp,
                    LocalWindowLayoutClass provides topLayoutClass,
                ) {
                    topSlot(topModifier)
                }
                if (showSecondary) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(hingeGapDp)
                            .background(MaterialTheme.colorScheme.background)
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
                    CompositionLocalProvider(LocalWindowLayoutClass provides bottomLayoutClass) {
                        bottomSlot(bottomModifier)
                    }
                }
                if (trailingTabletopBar != null) {
                    ThemedHorizontalDivider()
                }
                trailingTabletopBar?.invoke()
            }
        }

        SplitCockpitMode.BOOK -> {
            val layoutDirection = LocalLayoutDirection.current
            val hingeBounds = posture.hingeBoundsPx
            val minGapDp = resolveMinHingeGapDp(posture)
            val geometry = hingeBounds?.let { bounds ->
                with(density) {
                    computeHingeSplitGeometry(
                        containerOriginPx = containerOriginInWindow.x,
                        containerSizePx = containerWidthPx,
                        hingeStartPx = bounds.left.toFloat(),
                        hingeEndPx = bounds.right.toFloat(),
                        minHingeGapPx = minGapDp.dp.toPx(),
                        minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP.dp.toPx(),
                    )
                }
            }
            val directionalGeometry = geometry?.resolveForLayoutDirection(layoutDirection)
            val leadingSizeDp = directionalGeometry?.let { with(density) { it.startSizePx.toDp() } }
            val hingeGapDp = with(density) {
                directionalGeometry?.hingeGapPx?.toDp() ?: minGapDp.dp
            }
            Row(modifier = modifier.fillMaxSize()) {
                val leadingModifier = if (leadingSizeDp != null) {
                    Modifier
                        .width(leadingSizeDp)
                        .fillMaxHeight()
                } else {
                    Modifier
                        .weight(bookFallbackPrimaryWeight)
                        .fillMaxHeight()
                }
                val trailingModifier = if (leadingSizeDp != null) {
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                } else {
                    Modifier
                        .weight(bookFallbackSecondaryWeight)
                        .fillMaxHeight()
                }
                CompositionLocalProvider(LocalFoldableLeadingPaneSpanDp provides leadingSizeDp) {
                    movablePrimary(leadingModifier)
                }
                Box(
                    modifier = Modifier
                        .width(hingeGapDp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.background)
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
                movableSecondary(trailingModifier)
                trailingHorizontalRail?.invoke()
            }
        }

        SplitCockpitMode.PORTRAIT_STACKED -> {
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
                    if (trailingTabletopBar != null) TRAILING_TABLETOP_BAR_HEIGHT_DP else 0f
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
            Column(modifier = modifier.fillMaxSize()) {
                val topModifier = if (!showSecondary) {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(primaryWeight)
                }
                CompositionLocalProvider(
                    LocalFoldableLeadingPaneSpanDp provides null,
                    LocalWindowLayoutClass provides topLayoutClass,
                ) {
                    movablePrimary(topModifier)
                }
                if (showSecondary) {
                    ThemedHorizontalDivider()
                    CompositionLocalProvider(LocalWindowLayoutClass provides bottomLayoutClass) {
                        movableSecondary(
                            Modifier
                                .fillMaxWidth()
                                .weight(secondaryWeight),
                        )
                    }
                }
                if (trailingTabletopBar != null) {
                    ThemedHorizontalDivider()
                    trailingTabletopBar()
                }
            }
        }

        SplitCockpitMode.NONE -> {
            if (stackVerticallyWhenCompact) {
                Column(modifier = modifier.fillMaxSize()) {
                    movablePrimary(Modifier.fillMaxWidth())
                    if (compactVerticalSpacing > 0.dp) {
                        Spacer(Modifier.height(compactVerticalSpacing))
                    }
                    movableSecondary(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            } else {
                Row(modifier = modifier.fillMaxSize()) {
                    movablePrimary(
                        Modifier
                            .weight(primaryWeight)
                            .fillMaxHeight(),
                    )
                    ThemedVerticalDivider(color = verticalDividerColor)
                    movableSecondary(
                        Modifier
                            .weight(secondaryWeight)
                            .fillMaxHeight(),
                    )
                    trailingHorizontalRail?.invoke()
                }
            }
        }

        SplitCockpitMode.WIDE_HORIZONTAL,
        SplitCockpitMode.DESKTOP_FLOATERS,
        -> {
            Row(modifier = modifier.fillMaxSize()) {
                movablePrimary(
                    Modifier
                        .weight(primaryWeight)
                        .fillMaxHeight(),
                )
                ThemedVerticalDivider(color = verticalDividerColor)
                movableSecondary(
                    Modifier
                        .weight(secondaryWeight)
                        .fillMaxHeight(),
                )
                trailingHorizontalRail?.invoke()
            }
        }
    }
}
