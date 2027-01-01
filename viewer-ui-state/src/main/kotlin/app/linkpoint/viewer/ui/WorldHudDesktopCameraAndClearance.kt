package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings

/**
 * Models the exact width and height (in dp) of the movement pad toggle toolbar.
 *
 * On phone viewports (`< 800.dp`), joystick mode shows only the primary style toggle
 * (`world_movement_style_toggle`, plus optional `world_movement_hide_button` in auto-hide mode)
 * while `Always Run` and `Turn/Strafe` live in the Quick sheet and D-pad center.
 * On tablet viewports (`>= 800.dp`), the full 3-button joystick toolbar remains visible (wrapping
 * into a 2-column, 2-row grid if [isNarrowToolbar] is true and `buttonCount > 2`).
 * Every button preserves the hard `48dp` minimum touch-target floor even at 75% scale.
 */
fun computeMovementToolbarSizeDp(
    isNarrowToolbar: Boolean,
    useDpad: Boolean,
    autoHideWhenIdle: Boolean,
    buttonSizeDp: Float = 48f,
    spacingDp: Float = 6f,
    isTabletViewport: Boolean = false,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    maxWidthDp: Float = Float.POSITIVE_INFINITY,
): Pair<Float, Float> {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val scaledSpacing = (spacingDp * clampedScale).coerceIn(4f, 10f)
    val rawButtonSize = (buttonSizeDp * clampedScale).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    val buttonCount = when {
        useDpad && autoHideWhenIdle -> 2
        useDpad -> 1
        !isTabletViewport && autoHideWhenIdle -> 2
        !isTabletViewport -> 1
        autoHideWhenIdle -> 4
        else -> 3
    }
    return if (isNarrowToolbar && !useDpad && buttonCount > 2) {
        val cols = 2
        val rows = (buttonCount + 1) / 2
        val boundedBtn = if (maxWidthDp.isFinite()) {
            ((maxWidthDp - (cols - 1) * scaledSpacing) / cols)
                .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
                .coerceAtMost(rawButtonSize)
        } else {
            rawButtonSize
        }
        val width = cols * boundedBtn + (cols - 1) * scaledSpacing
        val height = rows * boundedBtn + (rows - 1) * scaledSpacing
        width to height
    } else {
        val cols = buttonCount
        val boundedBtn = if (maxWidthDp.isFinite() && cols > 0) {
            ((maxWidthDp - (cols - 1).coerceAtLeast(0) * scaledSpacing) / cols)
                .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
                .coerceAtMost(rawButtonSize)
        } else {
            rawButtonSize
        }
        val width = cols * boundedBtn + (cols - 1).coerceAtLeast(0) * scaledSpacing
        width to boundedBtn
    }
}

/**
 * Computes the pre-measurement fallback bounding size (width, height in dp) for the movement
 * pad column using [computeMovementToolbarSizeDp], 8dp vertical spacing, and the active pad
 * height (scaled touch-target reveal button when auto-hidden, scaled 3x3 D-pad span preserving
 * the `48.dp` button floor / `152.dp` minimum for D-pad, or [joystickDiameterDp] for joystick).
 */
fun computeMovementPadFallbackSizeDp(
    isNarrowToolbar: Boolean,
    useDpad: Boolean,
    autoHideWhenIdle: Boolean,
    movementPadRevealed: Boolean,
    joystickDiameterDp: Dp,
    isTabletViewport: Boolean = false,
    toolbarSpacingDp: Dp = HUD_SLOT_VERTICAL_GUTTER,
    movementPadScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Pair<Dp, Dp> {
    if (autoHideWhenIdle && !movementPadRevealed) {
        val revealSize = computeScaledTouchTargetDp(scale = movementPadScale)
        return revealSize to revealSize
    }
    val (toolbarWidth, toolbarHeight) = computeMovementToolbarSizeDp(
        isNarrowToolbar = isNarrowToolbar,
        useDpad = useDpad,
        autoHideWhenIdle = autoHideWhenIdle,
        isTabletViewport = isTabletViewport,
        scale = movementPadScale,
    )
    val dpadButtonSize = computeScaledTouchTargetDp(scale = movementPadScale)
    val dpadSpan = dpadButtonSize * 3 + 8.dp
    val activePadSize = if (useDpad) dpadSpan else joystickDiameterDp
    return maxOf(activePadSize, toolbarWidth.dp) to (toolbarHeight.dp + toolbarSpacingDp + activePadSize)
}

/**
 * Computes the pre-measurement fallback width (in dp) of the opposing Cam/Fly/Sit/HUD action
 * cluster for bottom-zone HUD clearance calculations.
 */
fun computeActionClusterFallbackWidthDp(
    compactActionRows: Boolean,
    isSeated: Boolean,
    isGroundSitting: Boolean,
    isFlying: Boolean,
    hasWornHud: Boolean,
    hudAdjustActive: Boolean = false,
    postureExpanded: Boolean = false,
    actionClusterScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val showSitChip = !isGroundSitting && !isFlying && (isSeated || postureExpanded)
    val showPostureButton = !isSeated && !isFlying
    val iconButtonSize = computeScaledTouchTargetDp(scale = actionClusterScale)
    val iconButtonDelta = iconButtonSize - HUD_MIN_TOUCH_TARGET
    val spacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionClusterScale)
    val spacingDelta = spacing - 6.dp
    val panClusterRowWidth = iconButtonSize * 3 + spacing * 2
    return if (compactActionRows) {
        val baseRowWidth = when {
            hasWornHud && hudAdjustActive -> {
                if (showPostureButton) {
                    166.dp + iconButtonDelta + spacingDelta * 2
                } else {
                    166.dp + spacingDelta
                }
            }

            showPostureButton -> 166.dp + iconButtonDelta + spacingDelta * 2

            !isSeated -> 158.dp + spacingDelta

            hasWornHud -> 162.dp + if (showSitChip) spacingDelta else 0.dp

            else -> 156.dp
        }
        val activeWidth = if (hasWornHud && hudAdjustActive) {
            maxOf(baseRowWidth, panClusterRowWidth)
        } else {
            baseRowWidth
        }
        activeWidth.coerceAtLeast(HUD_MIN_TOUCH_TARGET * 2 + spacing)
    } else {
        val baseRowWidth = when {
            !isSeated && showSitChip && hasWornHud -> 312.dp + iconButtonDelta + spacingDelta * 4

            !isSeated && !isFlying && hasWornHud -> 244.dp + iconButtonDelta + spacingDelta * 3

            (!isSeated && showSitChip) || (showSitChip && hasWornHud) -> {
                if (showPostureButton) {
                    228.dp + iconButtonDelta + spacingDelta * 3
                } else {
                    228.dp + spacingDelta * 2
                }
            }

            !isSeated && !isFlying -> 174.dp + iconButtonDelta + spacingDelta * 2

            !isSeated || showSitChip || hasWornHud -> 160.dp + spacingDelta

            else -> 96.dp
        }
        val activeWidth = if (hasWornHud && hudAdjustActive) {
            maxOf(baseRowWidth, panClusterRowWidth)
        } else {
            baseRowWidth
        }
        activeWidth.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
}

/**
 * Computes the pre-measurement fallback height (in dp) of the opposing Cam/Fly/Sit/HUD action
 * cluster for bottom-zone HUD clearance calculations.
 */
fun computeActionClusterFallbackHeightDp(
    compactActionRows: Boolean,
    isSeated: Boolean,
    isGroundSitting: Boolean,
    isFlying: Boolean,
    hasWornHud: Boolean,
    hudAdjustActive: Boolean = false,
    postureExpanded: Boolean = false,
    actionClusterScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val showVerticalRow = !isSeated && (isFlying || postureExpanded)
    val showSitChip = !isGroundSitting && !isFlying && (isSeated || postureExpanded)
    val rowHeight = computeScaledTouchTargetDp(scale = actionClusterScale)
    val rowSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionClusterScale)
    var rows = 1
    if (compactActionRows) {
        if (showSitChip || hasWornHud) rows++
        if (showVerticalRow) rows++
        if (hasWornHud) {
            rows++
            if (hudAdjustActive) rows += 2
        }
    } else {
        if (showVerticalRow) rows++
        if (hasWornHud) rows++
    }
    return rowHeight * rows + rowSpacing * (rows - 1).coerceAtLeast(0)
}

/** Resolved bottom-end padding offsets and width cap for [DesktopCameraHud] and [DesktopCameraHudTaskbarToggle]. */
data class DesktopCameraHudPlacement(
    val panelEndPaddingDp: Dp,
    val panelBottomPaddingDp: Dp,
    val taskbarEndPaddingDp: Dp,
    val taskbarBottomPaddingDp: Dp,
    val maxPanelWidthDp: Dp = DESKTOP_CAMERA_HUD_MAX_WIDTH,
) {
    /** Resolves the axis-aligned [HudRect] of [DesktopCameraHud] in viewport dp coordinates. */
    fun panelBounds(
        viewportWidthDp: Dp,
        viewportHeightDp: Dp,
        panelWidthDp: Dp = DESKTOP_CAMERA_HUD_WIDTH,
        panelHeightDp: Dp = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
        isRtl: Boolean = false,
    ): HudRect {
        val clampedPanelWidth = panelWidthDp.coerceAtMost(maxPanelWidthDp)
        val (left, right) = if (isRtl) {
            val safeViewportWidth = viewportWidthDp.coerceAtLeast(0.dp)
            val resolvedLeft = panelEndPaddingDp.coerceIn(0.dp, safeViewportWidth)
            val resolvedRight = (resolvedLeft + clampedPanelWidth.coerceAtLeast(0.dp))
                .coerceAtMost(safeViewportWidth)
            resolvedLeft to resolvedRight
        } else {
            val resolvedRight = (viewportWidthDp - panelEndPaddingDp).coerceAtLeast(0.dp)
            val resolvedLeft = (resolvedRight - clampedPanelWidth).coerceAtLeast(0.dp)
            resolvedLeft to resolvedRight
        }
        val bottom = (viewportHeightDp - panelBottomPaddingDp).coerceAtLeast(0.dp)
        val top = (bottom - panelHeightDp).coerceAtLeast(0.dp)
        return HudRect(
            left = left.value,
            top = top.value,
            right = right.value,
            bottom = bottom.value,
        )
    }

    /** Resolves the axis-aligned [HudRect] of [DesktopCameraHudTaskbarToggle] in viewport dp coordinates. */
    fun taskbarBounds(
        viewportWidthDp: Dp,
        viewportHeightDp: Dp,
        taskbarWidthDp: Dp = DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH,
        taskbarHeightDp: Dp = DESKTOP_TASKBAR_HEIGHT,
        isRtl: Boolean = false,
    ): HudRect {
        val (left, right) = if (isRtl) {
            val safeViewportWidth = viewportWidthDp.coerceAtLeast(0.dp)
            val resolvedLeft = taskbarEndPaddingDp.coerceIn(0.dp, safeViewportWidth)
            val resolvedRight = (resolvedLeft + taskbarWidthDp.coerceAtLeast(0.dp))
                .coerceAtMost(safeViewportWidth)
            resolvedLeft to resolvedRight
        } else {
            val resolvedRight = (viewportWidthDp - taskbarEndPaddingDp).coerceAtLeast(0.dp)
            val resolvedLeft = (resolvedRight - taskbarWidthDp).coerceAtLeast(0.dp)
            resolvedLeft to resolvedRight
        }
        val bottom = (viewportHeightDp - taskbarBottomPaddingDp).coerceAtLeast(0.dp)
        val top = (bottom - taskbarHeightDp).coerceAtLeast(0.dp)
        return HudRect(
            left = left.value,
            top = top.value,
            right = right.value,
            bottom = bottom.value,
        )
    }
}

/**
 * Resolves fixed 2D layout obstacle rectangles for [DesktopCameraHud] and
 * [DesktopCameraHudTaskbarToggle] on desktop viewports so dragged 2D HUD clusters cannot land on
 * top of them.
 */
fun computeDesktopCameraHudObstacleRects(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    placement: DesktopCameraHudPlacement,
    desktopCameraHudVisible: Boolean,
    panelWidthDp: Dp = DESKTOP_CAMERA_HUD_WIDTH,
    panelHeightDp: Dp = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
    taskbarWidthDp: Dp = DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH,
    taskbarHeightDp: Dp = DESKTOP_TASKBAR_HEIGHT,
    hasDesktopTaskbar: Boolean = false,
    isRtl: Boolean = false,
): List<HudRect> {
    if (!isDesktopHudViewport(viewportWidthDp = viewportWidthDp, viewportHeightDp = viewportHeightDp)) {
        return emptyList()
    }
    return buildList(2) {
        if (desktopCameraHudVisible) {
            add(
                placement.panelBounds(
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    panelWidthDp = panelWidthDp,
                    panelHeightDp = panelHeightDp,
                    isRtl = isRtl,
                ),
            )
        }
        if (!hasDesktopTaskbar) {
            add(
                placement.taskbarBounds(
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    taskbarWidthDp = taskbarWidthDp,
                    taskbarHeightDp = taskbarHeightDp,
                    isRtl = isRtl,
                ),
            )
        }
    }
}

/**
 * Computes the axis-aligned [HudRect] of [WorldTopCenterBannerSlot] in viewport dp coordinates
 * from a resolved [TopBannerSlotLayout].
 */
fun computeTopBannerBounds(
    viewportWidthDp: Dp,
    hudTopClearance: Dp,
    topBannerLayout: TopBannerSlotLayout,
    measuredBannerHeight: Dp = 0.dp,
    edgeMargin: Dp = 12.dp,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
    isRtl: Boolean = false,
): HudRect {
    val startMargin = maxOf(edgeMargin.value, topBannerLayout.startPaddingDp.value)
    val endMargin = topBannerLayout.endPaddingDp.value
    val leftMargin = if (isRtl) endMargin else startMargin
    val rightMargin = if (isRtl) startMargin else endMargin
    val bannerWidth = topBannerLayout.maxWidthDp.value
    val clearSpanEnd = (viewportWidthDp.value - rightMargin).coerceAtLeast(leftMargin)
    val clearSpanWidth = (clearSpanEnd - leftMargin).coerceAtLeast(0f)
    val bannerLeft = leftMargin + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
    val bannerTop = hudTopClearance.value
    val bannerHeight = maxOf(measuredBannerHeight, minBannerHeight).value
    return HudRect(
        left = bannerLeft,
        top = bannerTop,
        right = bannerLeft + bannerWidth,
        bottom = bannerTop + bannerHeight,
    )
}

/**
 * Computes the axis-aligned [HudRect] of [WorldMinimapHud] in its default top-end slot from a
 * resolved [WorldMinimapBudget] and [minimapTopClearance].
 */
fun computeDefaultMinimapBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    minimapTopClearance: Dp,
    minimapBudget: WorldMinimapBudget,
    extraHorizontalInsetDp: Dp = 0.dp,
    minimapEndPadding: Dp = 10.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    isRtl: Boolean = false,
): HudRect {
    val effectiveEndInset = maxOf(
        minimapEndPadding.value + extraHorizontalInsetDp.value,
        sideToolbarEndClearanceDp.value,
    )
    val (left, right) = if (isRtl) {
        val safeViewportWidth = viewportWidthDp.value.coerceAtLeast(0f)
        val resolvedLeft = effectiveEndInset.coerceIn(0f, safeViewportWidth)
        val resolvedRight = (resolvedLeft + minimapBudget.widthDp.value.coerceAtLeast(0f))
            .coerceAtMost(safeViewportWidth)
        resolvedLeft to resolvedRight
    } else {
        val resolvedRight = (viewportWidthDp.value - effectiveEndInset)
            .coerceAtLeast(minimapBudget.widthDp.value)
            .coerceAtMost(viewportWidthDp.value)
        val resolvedLeft = (resolvedRight - minimapBudget.widthDp.value).coerceAtLeast(0f)
        resolvedLeft to resolvedRight
    }
    val top = minimapTopClearance.value
    val bottom = (top + minimapBudget.totalHeightDp.value).coerceAtMost(viewportHeightDp.value)
    return HudRect(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
    )
}

/**
 * Computes non-overlapping bottom-end placement for [DesktopCameraHud] and
 * [DesktopCameraHudTaskbarToggle] on desktop HUD viewports (`>= 840.dp x 480.dp`).
 *
 * - Uses `maxOf(12.dp + extraHorizontalInsetDp, trailingDrawerClearance)` so drawer clearance is
 *   never double-counted against `horizontalEdge` from [computeDockedToolHostLayout].
 * - Stacks [DesktopCameraHud] above the active bottom-end cluster (`ACTION_CLUSTER` or right-handed
 *   `MOVEMENT_PAD`) plus [hudBottomClearance] and [HUD_SLOT_VERTICAL_GUTTER], falling back to
 *   [fallbackBottomEndClusterHeight] when measurement is zero.
 * - Clamps [DesktopCameraHud] below [hudTopClearance] so it never overlaps Top-End controls on
 *   `480.dp`-tall windows; when clamping would encroach on a tall bottom-end cluster (such as a
 *   right-handed `MOVEMENT_PAD` on `840x480dp`), shifts the panel startward clear of the cluster
 *   with [horizontalGutter] and clamps vertically and horizontally against active [minimapBounds]
 *   and [topBannerBounds] so none of the three surfaces intersect.
 */
fun computeDesktopCameraHudPlacement(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    extraHorizontalInsetDp: Dp = 0.dp,
    extraBottomInsetDp: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
    bottomEndClusterVisible: Boolean = true,
    measuredBottomEndClusterHeight: Dp = 0.dp,
    fallbackBottomEndClusterHeight: Dp = HUD_MIN_TOUCH_TARGET,
    measuredBottomEndClusterWidth: Dp = 0.dp,
    fallbackBottomEndClusterWidth: Dp = 0.dp,
    panelWidthDp: Dp = DESKTOP_CAMERA_HUD_WIDTH,
    panelHeightDp: Dp = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
    taskbarHeightDp: Dp = DESKTOP_TASKBAR_HEIGHT,
    verticalGutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    hasDesktopTaskbar: Boolean = false,
    minimapBounds: HudRect? = null,
    topBannerBounds: HudRect? = null,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    isRtl: Boolean = false,
): DesktopCameraHudPlacement {
    val baseEdgePadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHorizontalInsetDp
    val startEdgePadding = maxOf(baseEdgePadding, sideToolbarStartClearanceDp)
    val endOffset = maxOf(baseEdgePadding, trailingDrawerClearance, sideToolbarEndClearanceDp)
    val taskbarBottomOffset = 6.dp + extraBottomInsetDp
    val minPanelBottom = if (hasDesktopTaskbar) {
        HUD_HIDDEN_BOTTOM_CLEARANCE + extraBottomInsetDp
    } else {
        taskbarBottomOffset + taskbarHeightDp + verticalGutter
    }
    val effectiveClusterHeight = if (bottomEndClusterVisible) {
        if (measuredBottomEndClusterHeight > 0.dp) measuredBottomEndClusterHeight else fallbackBottomEndClusterHeight
    } else {
        0.dp
    }
    val requiredAboveClusterBottom = if (bottomEndClusterVisible) {
        hudBottomClearance + effectiveClusterHeight + verticalGutter
    } else {
        minPanelBottom
    }
    val desiredBottom = maxOf(requiredAboveClusterBottom, minPanelBottom)
    val clampedBottom = if (viewportHeightDp > 0.dp) {
        val maxBottomBelowTopClearance = (viewportHeightDp - hudTopClearance - panelHeightDp)
            .coerceAtLeast(minPanelBottom)
        minOf(desiredBottom, maxBottomBelowTopClearance)
    } else {
        desiredBottom
    }
    val collidesWithBottomEndClusterVertically = bottomEndClusterVisible && clampedBottom < requiredAboveClusterBottom
    val effectiveClusterWidth = if (measuredBottomEndClusterWidth > 0.dp) {
        measuredBottomEndClusterWidth
    } else {
        fallbackBottomEndClusterWidth
    }
    val maxPanelWidthDp = if (viewportWidthDp > 0.dp) {
        var budget = minOf(
            DESKTOP_CAMERA_HUD_MAX_WIDTH,
            (viewportWidthDp - startEdgePadding - endOffset).coerceAtLeast(DESKTOP_CAMERA_HUD_WIDTH),
        )
        if (bottomEndClusterVisible && effectiveClusterWidth > 0.dp) {
            val clusterClearBudget = (
                viewportWidthDp - startEdgePadding - endOffset - effectiveClusterWidth - horizontalGutter
                ).coerceAtLeast(DESKTOP_CAMERA_HUD_WIDTH)
            budget = minOf(budget, clusterClearBudget)
        }
        if (minimapBounds != null) {
            val availableStartSpan = if (isRtl) {
                viewportWidthDp - minimapBounds.right.dp
            } else {
                minimapBounds.left.dp
            }
            val minimapClearBudget = (
                availableStartSpan - startEdgePadding - horizontalGutter
                ).coerceAtLeast(DESKTOP_CAMERA_HUD_WIDTH)
            budget = minOf(budget, minimapClearBudget)
        }
        budget
    } else {
        DESKTOP_CAMERA_HUD_MAX_WIDTH
    }
    val effectivePanelWidthDp = panelWidthDp.coerceAtMost(maxPanelWidthDp)
    val maxSafeEnd = (viewportWidthDp - startEdgePadding - effectivePanelWidthDp)
        .coerceAtLeast(endOffset)

    var panelEnd = if (collidesWithBottomEndClusterVertically && effectiveClusterWidth > 0.dp) {
        val desiredEnd = endOffset + effectiveClusterWidth + horizontalGutter
        minOf(desiredEnd, maxSafeEnd)
    } else {
        endOffset
    }
    var panelBottom = clampedBottom

    fun panelRectAt(endPadding: Dp, bottomPadding: Dp): HudRect {
        val (left, right) = if (isRtl) {
            val safeViewportWidth = viewportWidthDp.coerceAtLeast(0.dp)
            val resolvedLeft = endPadding.coerceIn(0.dp, safeViewportWidth)
            val resolvedRight = (resolvedLeft + effectivePanelWidthDp.coerceAtLeast(0.dp))
                .coerceAtMost(safeViewportWidth)
            resolvedLeft to resolvedRight
        } else {
            val resolvedRight = (viewportWidthDp - endPadding).coerceAtLeast(0.dp)
            val resolvedLeft = (resolvedRight - effectivePanelWidthDp).coerceAtLeast(0.dp)
            resolvedLeft to resolvedRight
        }
        val bottom = (viewportHeightDp - bottomPadding).coerceAtLeast(0.dp)
        val top = (bottom - panelHeightDp).coerceAtLeast(0.dp)
        return HudRect(left.value, top.value, right.value, bottom.value)
    }

    if (viewportHeightDp > 0.dp && (minimapBounds != null || topBannerBounds != null)) {
        val topObstacles = buildList(2) {
            if (minimapBounds != null) add(minimapBounds)
            if (topBannerBounds != null) add(topBannerBounds)
        }
        val initialRect = panelRectAt(panelEnd, panelBottom)
        val shiftedStartward = collidesWithBottomEndClusterVertically && effectiveClusterWidth > 0.dp
        val overlapsTopObstacle = topObstacles.any { initialRect.overlaps(it) }

        if (!shiftedStartward && overlapsTopObstacle && bottomEndClusterVisible && effectiveClusterWidth > 0.dp) {
            val desiredEnd = endOffset + effectiveClusterWidth + horizontalGutter
            panelEnd = minOf(desiredEnd, maxSafeEnd)
        }

        val isClearOfBottomEndClusterHorizontally = !bottomEndClusterVisible || panelEnd > endOffset
        if (isClearOfBottomEndClusterHorizontally) {
            val minSafeBottom = maxOf(hudBottomClearance, minPanelBottom)

            fun lowerBelowOverlappingObstacles(currentEnd: Dp, currentBottom: Dp): Dp {
                var resolvedBottom = currentBottom
                val candidateRect = panelRectAt(currentEnd, resolvedBottom)
                for (obstacle in topObstacles) {
                    val horizontallyOverlaps = candidateRect.left < obstacle.right && candidateRect.right > obstacle.left
                    if (horizontallyOverlaps && candidateRect.top < obstacle.bottom + verticalGutter.value) {
                        val maxBottomBelowObstacle = (viewportHeightDp.value - (obstacle.bottom + verticalGutter.value) - panelHeightDp.value).dp
                        resolvedBottom = minOf(resolvedBottom, maxBottomBelowObstacle).coerceAtLeast(minSafeBottom)
                    }
                }
                return resolvedBottom
            }

            panelBottom = lowerBelowOverlappingObstacles(panelEnd, panelBottom)

            if (minimapBounds != null) {
                val postLowerRect = panelRectAt(panelEnd, panelBottom)
                if (postLowerRect.overlaps(minimapBounds)) {
                    val endToClearMinimap = if (isRtl) {
                        (minimapBounds.right + horizontalGutter.value).dp
                    } else {
                        (viewportWidthDp.value - minimapBounds.left + horizontalGutter.value).dp
                    }
                    if (endToClearMinimap <= maxSafeEnd) {
                        panelEnd = maxOf(panelEnd, endToClearMinimap).coerceAtMost(maxSafeEnd)
                        panelBottom = lowerBelowOverlappingObstacles(panelEnd, panelBottom)
                    }
                }
            }
        }
    }

    return DesktopCameraHudPlacement(
        panelEndPaddingDp = panelEnd,
        panelBottomPaddingDp = panelBottom,
        taskbarEndPaddingDp = endOffset,
        taskbarBottomPaddingDp = taskbarBottomOffset,
        maxPanelWidthDp = maxPanelWidthDp,
    )
}

/**
 * Computes the vertical top offset for floating drawers, mini-map, autopilot strip, and MCP
 * approval cards directly below the measured top-start HUD stack with an 8dp vertical gutter.
 *
 * Enforces [minTopBarHeight] so top-end persistent controls (Zen toggle and MCP kill switch)
 * are always cleared even before the first [onSizeChanged] callback or when only the compact
 * essentials row is visible.
 */
fun computeHudTopClearance(
    measuredTopHudHeight: Dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minTopBarHeight: Dp = HUD_MIN_TOP_BAR_HEIGHT,
): Dp = maxOf(measuredTopHudHeight, minTopBarHeight) + gutter

/**
 * Computes the vertical bottom offset for bottom HUD slots directly above the measured bottom
 * chat and live-caption column with an 8dp vertical gutter.
 *
 * When [bottomColumnVisible] is true, enforces [minBottomBarHeight] + [extraBottomPadding]
 * so the persistent chat bar is cleared even before the first `onSizeChanged` callback.
 * When [bottomColumnVisible] is false (e.g. Zen mode or active pick), returns
 * [hiddenClearance] + [extraBottomPadding].
 */
fun computeHudBottomClearance(
    measuredBottomHudHeight: Dp,
    bottomColumnVisible: Boolean,
    extraBottomPadding: Dp = 0.dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minBottomBarHeight: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    hiddenClearance: Dp = HUD_HIDDEN_BOTTOM_CLEARANCE,
): Dp = if (bottomColumnVisible) {
    maxOf(measuredBottomHudHeight, minBottomBarHeight + extraBottomPadding) + gutter
} else {
    hiddenClearance + extraBottomPadding
}

/**
 * Computes the trailing end padding for the top-start essentials bar so it never collides with
 * the dynamically measured top-end control row (Zen toggle, notification bell, MCP kill switch).
 */
fun computeHudTopStartEndPadding(
    measuredTopEndWidth: Dp,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    minTopEndWidth: Dp = HUD_MIN_TOP_END_WIDTH,
): Dp = maxOf(measuredTopEndWidth, minTopEndWidth) + gutter

/**
 * Computes the vertical top offset for the default Top-Center [Hud2dClusterId.HOP_ITINERARY]
 * cluster. Because [hudTopClearance] already includes user `extraHudPadTop`, this returns
 * [hudTopClearance] directly when no top banner is active, or offsets cleanly below the active
 * banner's measured height (floored by [minBannerHeight]) plus [gutter].
 */
fun computeHopItineraryTopClearance(
    hudTopClearance: Dp,
    bannerActive: Boolean,
    measuredBannerHeight: Dp = 0.dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): Dp = if (bannerActive) {
    hudTopClearance + maxOf(measuredBannerHeight, minBannerHeight) + gutter
} else {
    hudTopClearance
}

/**
 * Computes the maximum rendered width for [HopItineraryHudPill] so scaling up to
 * [HudOverlayLayoutSettings.MAX_CLUSTER_SCALE] (`1.40f`) never exceeds [maxWidth] (e.g.
 * `topBannerLayout.maxWidthDp`), while scaling below `1.0f` still shrinks proportionally.
 */
fun computeHopItineraryPillMaxWidth(
    maxWidth: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return minOf(maxWidth, maxWidth * clampedScale).coerceAtLeast(0.dp)
}

/**
 * Computes the vertical top offset for [WorldMinimapHud]. On compact phones (`maxWidth < 600.dp`),
 * whenever a top-center priority banner (autopilot strip, MCP approval card, etc.) and/or the
 * default-slot [Hud2dClusterId.HOP_ITINERARY] pill is active, the minimap shifts cleanly below
 * the combined top stack with an 8dp vertical gutter between each stacked item.
 */
fun computeMinimapTopClearance(
    hudTopClearance: Dp,
    measuredBannerHeight: Dp,
    isCompactPhone: Boolean,
    bannerActive: Boolean,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
    hopItineraryActive: Boolean = false,
    measuredHopItineraryHeight: Dp = 0.dp,
    minHopItineraryHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): Dp {
    if (!isCompactPhone) return hudTopClearance
    var topClearance = computeHopItineraryTopClearance(
        hudTopClearance = hudTopClearance,
        bannerActive = bannerActive,
        measuredBannerHeight = measuredBannerHeight,
        gutter = gutter,
        minBannerHeight = minBannerHeight,
    )
    if (hopItineraryActive) {
        topClearance += maxOf(measuredHopItineraryHeight, minHopItineraryHeight) + gutter
    }
    return topClearance
}

/**
 * Computes the combined measured height of persistent bottom HUD chrome (live captions + chat
 * input bar), including inter-item spacing and extra bottom padding.
 */
fun computeMeasuredBottomHudHeight(
    liveCaptionHeightDp: Dp,
    chatInputBarHeightDp: Dp,
    extraBottomPadding: Dp,
): Dp {
    val persistentBottomChromeVisible = liveCaptionHeightDp > 0.dp || chatInputBarHeightDp > 0.dp
    if (!persistentBottomChromeVisible) return 0.dp
    val interItemSpacing = if (liveCaptionHeightDp > 0.dp && chatInputBarHeightDp > 0.dp) 4.dp else 0.dp
    return liveCaptionHeightDp + chatInputBarHeightDp + interItemSpacing + 12.dp + extraBottomPadding
}

/**
 * Computes default-mode bottom padding for [VoiceLiveCaptionOverlay] so captions clear the full
 * measured persistent chat chrome (input bar plus any active soundboard/roleplay strips).
 *
 * Reads only [measuredChatChromeHeightDp] (never live-caption height) to avoid layout feedback loops.
 */
fun computeVoiceLiveCaptionBottomPadding(
    measuredChatChromeHeightDp: Dp,
    chatBarMinHeight: Dp,
    extraHudPadBottom: Dp = 0.dp,
): Dp = maxOf(measuredChatChromeHeightDp, chatBarMinHeight) + 12.dp + extraHudPadBottom

/**
 * Computes the protected top-end HUD bounds (Zen toggle / notification bell / MCP kill switch)
 * used by 2D HUD cluster drag-and-drop collision avoidance.
 */
fun computeProtectedTopEndBounds(
    viewportWidthDp: Dp,
    measuredTopEndWidthDp: Dp,
    measuredTopEndHeightDp: Dp,
    extraHorizontalPadding: Dp,
    extraTopPadding: Dp,
    isRtl: Boolean = false,
): HudRect {
    val safeViewportWidth = viewportWidthDp.value.coerceAtLeast(0f)
    val topEndWidthDp = measuredTopEndWidthDp.value.coerceAtLeast(HUD_MIN_TOP_END_WIDTH.value)
    val topEndHeightDp = measuredTopEndHeightDp.value.coerceAtLeast(48f)
    val topEndMargin = 8f + extraHorizontalPadding.value
    val topEndTop = 8f + extraTopPadding.value
    val (left, right) = if (isRtl) {
        val resolvedLeft = topEndMargin.coerceIn(0f, safeViewportWidth)
        val resolvedRight = (resolvedLeft + topEndWidthDp.coerceAtLeast(0f))
            .coerceAtMost(safeViewportWidth)
        resolvedLeft to resolvedRight
    } else {
        val resolvedRight = (viewportWidthDp.value - topEndMargin).coerceAtLeast(0f)
        val resolvedLeft = (resolvedRight - topEndWidthDp).coerceAtLeast(0f)
        resolvedLeft to resolvedRight
    }
    return HudRect(
        left = left,
        top = topEndTop,
        right = right,
        bottom = topEndTop + topEndHeightDp,
    )
}
