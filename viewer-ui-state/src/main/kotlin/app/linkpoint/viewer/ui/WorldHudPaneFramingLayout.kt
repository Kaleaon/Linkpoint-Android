package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarDisplayMode

val HUD_SIDE_TOOLBAR_ICONS_ONLY_BASE_WIDTH: Dp = 64.dp
val HUD_SIDE_TOOLBAR_ICONS_AND_LABELS_BASE_WIDTH: Dp = 152.dp
val HUD_SIDE_TOOLBAR_LABELS_MIN_WIDTH: Dp = 88.dp

/**
 * Resolved height, width, and edge padding bounds for [WorldHudSideToolbarDockRail] inside a
 * hinge-safe [WorldHudToolbarDockSlot].
 */
data class WorldSideToolbarDockRailBounds(
    val maxRailHeightDp: Dp,
    val maxRailWidthDp: Dp,
    val bottomPaddingDp: Dp,
    val rightEndPaddingDp: Dp,
)

/**
 * Scaled chip height, item spacing, and width cap for a side toolbar dock rail.
 */
data class WorldSideToolbarScaledMetrics(
    val chipMinHeightDp: Dp,
    val itemSpacingDp: Dp,
    val effectiveMaxWidthDp: Dp,
    val effectiveDisplayMode: HudToolbarDisplayMode,
)

/**
 * Resolved viewport-space bounds, horizontal edge-band clearances, and scaled rail dimensions
 * for active Left and Right side toolbar dock rails.
 */
data class WorldSideToolbarEdgeBandReserves(
    val leftRailBounds: HudRect? = null,
    val rightRailBounds: HudRect? = null,
    val leftReservedWidthDp: Dp = 0.dp,
    val rightReservedWidthDp: Dp = 0.dp,
    val leftEffectiveDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    val rightEffectiveDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    val leftMaxRailWidthDp: Dp = HUD_MIN_TOUCH_TARGET,
    val rightMaxRailWidthDp: Dp = HUD_MIN_TOUCH_TARGET,
    val chipMinHeightDp: Dp = HUD_MIN_TOUCH_TARGET,
    val itemSpacingDp: Dp = 8.dp,
) {
    val activeRailObstacleRects: List<HudRect>
        get() = buildList(2) {
            leftRailBounds?.let(::add)
            rightRailBounds?.let(::add)
        }
}

/**
 * Computes scaled chip height (preserving [HUD_MIN_TOUCH_TARGET]), item spacing, effective display
 * mode, and width cap for [WorldHudSideToolbarDockRail].
 *
 * When [displayMode] is [HudToolbarDisplayMode.ICONS_AND_LABELS] but [maxRailWidthDp] is narrower
 * than [HUD_SIDE_TOOLBAR_LABELS_MIN_WIDTH], compacts to [HudToolbarDisplayMode.ICONS_ONLY] so
 * chips remain legible and corner controls stay clear.
 */
fun computeWorldSideToolbarScaledMetrics(
    displayMode: HudToolbarDisplayMode,
    sideToolbarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxRailWidthDp: Dp = HUD_SIDE_TOOLBAR_ICONS_AND_LABELS_BASE_WIDTH,
    baseSpacingDp: Dp = 8.dp,
): WorldSideToolbarScaledMetrics {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(sideToolbarScale)
    val chipMinHeight = computeScaledTouchTargetDp(scale = clampedScale)
    val itemSpacing = computeScaledHudSpacingDp(baseSpacing = baseSpacingDp, scale = clampedScale)
    val iconsOnlyCap = (HUD_SIDE_TOOLBAR_ICONS_ONLY_BASE_WIDTH.value * clampedScale).dp
        .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val labelsCap = (HUD_SIDE_TOOLBAR_ICONS_AND_LABELS_BASE_WIDTH.value * clampedScale).dp
        .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val boundedMaxWidth = maxRailWidthDp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val effectiveDisplayMode = if (
        displayMode == HudToolbarDisplayMode.ICONS_AND_LABELS &&
        boundedMaxWidth < HUD_SIDE_TOOLBAR_LABELS_MIN_WIDTH
    ) {
        HudToolbarDisplayMode.ICONS_ONLY
    } else {
        displayMode
    }
    val modeCap = if (effectiveDisplayMode == HudToolbarDisplayMode.ICONS_ONLY) iconsOnlyCap else labelsCap
    val effectiveMaxWidth = minOf(boundedMaxWidth, modeCap).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    return WorldSideToolbarScaledMetrics(
        chipMinHeightDp = chipMinHeight,
        itemSpacingDp = itemSpacing,
        effectiveMaxWidthDp = effectiveMaxWidth,
        effectiveDisplayMode = effectiveDisplayMode,
    )
}

/**
 * Pure, JVM-testable resolver combining measured side-rail dimensions (when available) with
 * deterministic fallback bounds so frame-1 HUD layout does not jump and active Left/Right rails
 * reserve clean horizontal edge bands without overlapping core 2D HUD controls.
 */
fun resolveWorldSideToolbarEdgeBandReserves(
    visible: Boolean,
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    leftButtonCount: Int,
    rightButtonCount: Int,
    leftDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    rightDisplayMode: HudToolbarDisplayMode = HudToolbarDisplayMode.DEFAULT,
    sideToolbarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    topClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    bottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    edgePaddingDp: Dp = HUD_BOTTOM_CLUSTER_EDGE_PADDING,
    trailingDrawerClearanceDp: Dp = 0.dp,
    extraEndClearanceDp: Dp = 0.dp,
    baseSpacingDp: Dp = 8.dp,
    measuredLeftWidthDp: Dp = 0.dp,
    measuredLeftHeightDp: Dp = 0.dp,
    measuredRightWidthDp: Dp = 0.dp,
    measuredRightHeightDp: Dp = 0.dp,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics = WorldHudFoldableSafePaneMetrics.unconstrained(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    ),
    horizontalGutterDp: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    isRtl: Boolean = false,
): WorldSideToolbarEdgeBandReserves {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(sideToolbarScale)
    val baseMetrics = computeWorldSideToolbarScaledMetrics(
        displayMode = HudToolbarDisplayMode.ICONS_ONLY,
        sideToolbarScale = clampedScale,
        baseSpacingDp = baseSpacingDp,
    )
    if (!visible || viewportWidthDp <= 0.dp || viewportHeightDp <= 0.dp || (leftButtonCount <= 0 && rightButtonCount <= 0)) {
        return WorldSideToolbarEdgeBandReserves(
            chipMinHeightDp = baseMetrics.chipMinHeightDp,
            itemSpacingDp = baseMetrics.itemSpacingDp,
        )
    }

    val leftActive = leftButtonCount > 0
    val rightActive = rightButtonCount > 0
    val bothActive = leftActive && rightActive
    val isBookConstrained = foldableSafePanes.isBookConstrained
    val isTabletopConstrained = foldableSafePanes.isTabletopConstrained
    val safeEdgePad = edgePaddingDp.coerceAtLeast(0.dp)
    val safeGutter = horizontalGutterDp.coerceAtLeast(0.dp)

    val centerCapPerRail: Dp = if (isBookConstrained) {
        viewportWidthDp
    } else {
        val minCenterClearance = if (bothActive) {
            maxOf(216.dp, viewportWidthDp * 0.44f)
        } else {
            maxOf(196.dp, viewportWidthDp * 0.50f)
        }
        val availableForRails = if (bothActive) {
            ((viewportWidthDp - minCenterClearance - safeEdgePad * 2 - safeGutter * 2) * 0.5f)
        } else {
            viewportWidthDp - minCenterClearance - safeEdgePad * 2 - safeGutter
        }
        availableForRails.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }

    fun resolveRail(
        isLeft: Boolean,
        buttonCount: Int,
        requestedMode: HudToolbarDisplayMode,
        measuredWidthDp: Dp,
        measuredHeightDp: Dp,
    ): Triple<HudRect, Dp, WorldSideToolbarScaledMetrics> {
        val paneWidth = when {
            isBookConstrained -> if (isLeft) foldableSafePanes.topPaneWidthDp else foldableSafePanes.bottomPaneWidthDp
            isTabletopConstrained -> foldableSafePanes.topPaneWidthDp
            else -> viewportWidthDp
        }
        val paneHeight = when {
            isBookConstrained -> if (isLeft) foldableSafePanes.topPaneHeightDp else foldableSafePanes.bottomPaneHeightDp
            isTabletopConstrained -> foldableSafePanes.topPaneHeightDp
            else -> viewportHeightDp
        }
        val postureKind = when {
            isBookConstrained -> DevicePostureKind.BOOK
            isTabletopConstrained -> DevicePostureKind.TABLETOP
            else -> DevicePostureKind.FLAT
        }
        val framing = computeWorldSideToolbarDockRailBounds(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            paneWidthDp = paneWidth,
            paneHeightDp = paneHeight,
            isConstrained = foldableSafePanes.isConstrained,
            postureKind = postureKind,
            topClearanceDp = topClearanceDp,
            bottomClearanceDp = bottomClearanceDp,
            edgePaddingDp = safeEdgePad,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp,
            extraEndClearanceDp = if (isLeft) 0.dp else extraEndClearanceDp,
        )
        val combinedMaxWidth = minOf(framing.maxRailWidthDp, centerCapPerRail)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        val scaled = computeWorldSideToolbarScaledMetrics(
            displayMode = requestedMode,
            sideToolbarScale = clampedScale,
            maxRailWidthDp = combinedMaxWidth,
            baseSpacingDp = baseSpacingDp,
        )
        val fallbackWidth = if (scaled.effectiveDisplayMode == HudToolbarDisplayMode.ICONS_ONLY) {
            minOf(scaled.chipMinHeightDp, scaled.effectiveMaxWidthDp)
        } else {
            scaled.effectiveMaxWidthDp
        }.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        val rawFallbackHeight = (
            buttonCount * scaled.chipMinHeightDp.value +
                (buttonCount - 1).coerceAtLeast(0) * scaled.itemSpacingDp.value
            ).dp
        val fallbackHeight = rawFallbackHeight
            .coerceAtMost(framing.maxRailHeightDp)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        val effectiveWidth = (if (measuredWidthDp > 0.dp) measuredWidthDp else fallbackWidth)
            .coerceIn(HUD_MIN_TOUCH_TARGET, scaled.effectiveMaxWidthDp)
        val effectiveHeight = (if (measuredHeightDp > 0.dp) measuredHeightDp else fallbackHeight)
            .coerceIn(HUD_MIN_TOUCH_TARGET, framing.maxRailHeightDp)

        val containerHeight = if (foldableSafePanes.isConstrained) paneHeight else viewportHeightDp
        val availableVerticalSpan = (containerHeight - topClearanceDp - framing.bottomPaddingDp)
            .coerceAtLeast(effectiveHeight)
        val topDp = (topClearanceDp + (availableVerticalSpan - effectiveHeight) * 0.5f)
            .coerceIn(0.dp, (viewportHeightDp - effectiveHeight).coerceAtLeast(0.dp))
        val bottomDp = (topDp + effectiveHeight).coerceAtMost(viewportHeightDp)

        val rect: HudRect
        val reservedWidthDp: Dp
        if (isLeft) {
            val startInsetDp = safeEdgePad.coerceIn(0.dp, (viewportWidthDp - effectiveWidth).coerceAtLeast(0.dp))
            val (leftDp, rightDp) = if (isRtl) {
                val resolvedRight = (viewportWidthDp - startInsetDp).coerceIn(effectiveWidth, viewportWidthDp)
                val resolvedLeft = (resolvedRight - effectiveWidth).coerceAtLeast(0.dp)
                resolvedLeft to resolvedRight
            } else {
                val resolvedLeft = startInsetDp
                val resolvedRight = (resolvedLeft + effectiveWidth).coerceAtMost(viewportWidthDp)
                resolvedLeft to resolvedRight
            }
            rect = HudRect(
                left = leftDp.value,
                top = topDp.value,
                right = rightDp.value,
                bottom = bottomDp.value,
            )
            reservedWidthDp = startInsetDp + effectiveWidth + safeGutter
        } else {
            val endPad = framing.rightEndPaddingDp.coerceAtLeast(safeEdgePad)
            val (leftDp, rightDp) = if (isRtl) {
                val resolvedLeft = endPad.coerceIn(0.dp, (viewportWidthDp - effectiveWidth).coerceAtLeast(0.dp))
                val resolvedRight = (resolvedLeft + effectiveWidth).coerceAtMost(viewportWidthDp)
                resolvedLeft to resolvedRight
            } else {
                val resolvedRight = (viewportWidthDp - endPad).coerceIn(effectiveWidth, viewportWidthDp)
                val resolvedLeft = (resolvedRight - effectiveWidth).coerceAtLeast(0.dp)
                resolvedLeft to resolvedRight
            }
            rect = HudRect(
                left = leftDp.value,
                top = topDp.value,
                right = rightDp.value,
                bottom = bottomDp.value,
            )
            reservedWidthDp = endPad + effectiveWidth + safeGutter
        }
        return Triple(rect, reservedWidthDp, scaled)
    }

    val leftResolved = if (leftActive) {
        resolveRail(
            isLeft = true,
            buttonCount = leftButtonCount,
            requestedMode = leftDisplayMode,
            measuredWidthDp = measuredLeftWidthDp,
            measuredHeightDp = measuredLeftHeightDp,
        )
    } else {
        null
    }
    val rightResolved = if (rightActive) {
        resolveRail(
            isLeft = false,
            buttonCount = rightButtonCount,
            requestedMode = rightDisplayMode,
            measuredWidthDp = measuredRightWidthDp,
            measuredHeightDp = measuredRightHeightDp,
        )
    } else {
        null
    }

    return WorldSideToolbarEdgeBandReserves(
        leftRailBounds = leftResolved?.first,
        rightRailBounds = rightResolved?.first,
        leftReservedWidthDp = leftResolved?.second ?: 0.dp,
        rightReservedWidthDp = rightResolved?.second ?: 0.dp,
        leftEffectiveDisplayMode = leftResolved?.third?.effectiveDisplayMode ?: leftDisplayMode,
        rightEffectiveDisplayMode = rightResolved?.third?.effectiveDisplayMode ?: rightDisplayMode,
        leftMaxRailWidthDp = leftResolved?.third?.effectiveMaxWidthDp ?: HUD_MIN_TOUCH_TARGET,
        rightMaxRailWidthDp = rightResolved?.third?.effectiveMaxWidthDp ?: HUD_MIN_TOUCH_TARGET,
        chipMinHeightDp = baseMetrics.chipMinHeightDp,
        itemSpacingDp = baseMetrics.itemSpacingDp,
    )
}

/**
 * Pure, JVM-testable guard returning whether active side toolbar dock rails should reserve
 * horizontal edge bands in the 2D HUD safe area and cluster solver.
 *
 * Unlike [shouldShowWorldSideToolbarDockRails], this remains `true` while `hud2dEditLayoutMode`
 * is active so live interactive rails stay hidden during drags while their edge-band reserves
 * persist as shaded keep-out zones and clusters do not jump horizontally when exiting edit mode.
 */
fun shouldReserveWorldSideToolbarEdgeBands(
    zenMode: Boolean,
    hasSelectedPick: Boolean,
    isOneHandedActive: Boolean,
    showArPassthroughHud: Boolean,
    anyOverlayOpen: Boolean,
    dockedViewportHostActive: Boolean,
): Boolean = !zenMode &&
    !hasSelectedPick &&
    !isOneHandedActive &&
    !showArPassthroughHud &&
    !anyOverlayOpen &&
    !dockedViewportHostActive

/**
 * Pure, JVM-testable visibility guard for `WorldSideToolbarDockRails`.
 *
 * Suppresses side toolbar dock rails whenever Zen mode, an active object pick, one-handed HUD
 * mode, 2D HUD layout editing, AR camera passthrough, any modal/blocking overlay, or a docked
 * viewport tool/camera host is active so scrollable side rails never cover overlays or intercept
 * edge drags.
 */
fun shouldShowWorldSideToolbarDockRails(
    zenMode: Boolean,
    hasSelectedPick: Boolean,
    isOneHandedActive: Boolean,
    hud2dEditLayoutMode: Boolean,
    showArPassthroughHud: Boolean,
    anyOverlayOpen: Boolean,
    dockedViewportHostActive: Boolean,
): Boolean = !hud2dEditLayoutMode &&
    shouldReserveWorldSideToolbarEdgeBands(
        zenMode = zenMode,
        hasSelectedPick = hasSelectedPick,
        isOneHandedActive = isOneHandedActive,
        showArPassthroughHud = showArPassthroughHud,
        anyOverlayOpen = anyOverlayOpen,
        dockedViewportHostActive = dockedViewportHostActive,
    )

/**
 * Pure, JVM-testable resolver combining standard HUD bottom clearance, extra HUD bottom inset, and
 * any unconsumed IME bottom inset so side toolbar rails stay above the soft keyboard on flat and
 * book postures.
 */
fun computeWorldSideToolbarDockRailBottomClearanceDp(
    hudBottomClearanceDp: Dp,
    extraHudPadBottomDp: Dp,
    unconsumedHudImeBottomInsetDp: Dp,
): Dp = maxOf(hudBottomClearanceDp.coerceAtLeast(0.dp), extraHudPadBottomDp.coerceAtLeast(0.dp)) +
    unconsumedHudImeBottomInsetDp.coerceAtLeast(0.dp)

/**
 * Pure, JVM-testable resolver computing side toolbar rail bounds from active pane metrics across
 * `FLAT`, `BOOK`, and `TABLETOP` postures.
 *
 * - In `TABLETOP` posture, rails anchor to the upper pane above the horizontal hinge, so lower-pane
 *   [bottomClearanceDp] is replaced with [tabletopBottomMarginDp] and subtracted from
 *   [paneHeightDp] alongside [topClearanceDp].
 * - In `BOOK` posture, [maxRailWidthDp] scales from `paneWidthDp * 0.34f` (instead of full viewport
 *   width) and [rightEndPaddingDp] ignores [trailingDrawerClearanceDp] so docked drawer clearance
 *   does not push the trailing rail across the vertical hinge, while clamping [extraEndClearanceDp]
 *   within the trailing pane to keep at least [HUD_MIN_TOUCH_TARGET] width.
 * - In `FLAT` (unconstrained) posture, preserves full-viewport sizing and clearances verbatim.
 */
fun computeWorldSideToolbarDockRailBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    paneWidthDp: Dp,
    paneHeightDp: Dp,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
    topClearanceDp: Dp,
    bottomClearanceDp: Dp,
    edgePaddingDp: Dp,
    trailingDrawerClearanceDp: Dp,
    tabletopBottomMarginDp: Dp = HUD_SLOT_VERTICAL_GUTTER,
    extraEndClearanceDp: Dp = 0.dp,
): WorldSideToolbarDockRailBounds {
    val isTabletopConstrained = isConstrained && postureKind == DevicePostureKind.TABLETOP
    val isBookConstrained = isConstrained && postureKind == DevicePostureKind.BOOK

    val effectiveBottomPadding = if (isTabletopConstrained) {
        tabletopBottomMarginDp.coerceAtLeast(0.dp)
    } else {
        bottomClearanceDp
    }
    val effectiveHeight = if (isConstrained) {
        (paneHeightDp - topClearanceDp - effectiveBottomPadding).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    } else {
        (viewportHeightDp - topClearanceDp - bottomClearanceDp).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
    val sanitizedExtraEndClearance = extraEndClearanceDp.coerceAtLeast(0.dp)
    val effectiveRightEndPadding = if (isBookConstrained) {
        val maxBookEndPadding = (paneWidthDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(edgePaddingDp)
        maxOf(edgePaddingDp, sanitizedExtraEndClearance).coerceAtMost(maxBookEndPadding)
    } else {
        maxOf(edgePaddingDp, trailingDrawerClearanceDp, sanitizedExtraEndClearance)
    }
    val effectiveMaxRailWidth = if (isBookConstrained) {
        val availableBookPaneWidth = (paneWidthDp - effectiveRightEndPadding).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        minOf(paneWidthDp * 0.34f, availableBookPaneWidth).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    } else {
        (viewportWidthDp * 0.34f).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
    return WorldSideToolbarDockRailBounds(
        maxRailHeightDp = effectiveHeight,
        maxRailWidthDp = effectiveMaxRailWidth,
        bottomPaddingDp = effectiveBottomPadding,
        rightEndPaddingDp = effectiveRightEndPadding,
    )
}

/**
 * Pure, JVM-testable resolver for [DesktopCameraHudTaskbarToggle] end padding inside its
 * [HingeSafeOverlayFrame].
 *
 * When constrained in `BOOK` posture, returns `HUD_BOTTOM_CLUSTER_EDGE_PADDING +
 * extraHorizontalInsetDp` so [trailingDrawerClearance] baked into [placementEndPaddingDp] never
 * pushes the toggle across the vertical book hinge. On `FLAT` and `TABLETOP` postures, preserves
 * [placementEndPaddingDp] verbatim.
 */
fun computeDesktopCameraTaskbarToggleEndPaddingDp(
    placementEndPaddingDp: Dp,
    extraHorizontalInsetDp: Dp,
    isConstrained: Boolean,
    postureKind: DevicePostureKind,
): Dp = if (isConstrained && postureKind == DevicePostureKind.BOOK) {
    HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHorizontalInsetDp
} else {
    placementEndPaddingDp
}
