package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver

/** Resolved top-region HUD slot bounding boxes for collision verification. */
data class WorldHudTopLayoutGeometry(
    val topStartBounds: HudRect?,
    val topEndBounds: HudRect,
    val bannerBounds: HudRect?,
    val minimapBounds: HudRect?,
    val minimapCollapsedToPill: Boolean = false,
    val topStartContentWidthDp: Float = topStartBounds?.width ?: 0f,
    val perfLagBounds: HudRect? = null,
    val hopItineraryBounds: HudRect? = null,
)

/** Resolved bottom-region HUD slot bounding boxes for collision verification. */
data class WorldHudBottomLayoutGeometry(
    val movementPadBounds: HudRect,
    val actionClusterBounds: HudRect,
    val standButtonBounds: HudRect?,
    val chatBarBounds: HudRect?,
    val standButtonBottomPaddingDp: Float,
    val compactActionRows: Boolean,
    val joystickDiameterDp: Float = HUD_COMPACT_JOYSTICK_DIAMETER.value,
)

fun estimateDefaultTopStartChipWidthsDp(
    isTabletViewport: Boolean,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
): List<Float> {
    val densityTokens = LookResolver.densityTokensFor(densityProfile)
    return defaultTopEssentialsChips(isTabletViewport = isTabletViewport).map { chip ->
        chip.estimatedWidthDp(
            densityTokens = densityTokens,
            fontScale = fontScale,
            clockDisplayMode = clockDisplayMode,
        )
    }
}

/**
 * Models the exact width and height (in dp) of the top-start essentials bar
 * (`Voice`, `Quick`, `Tools` by default on phones) given the available horizontal width.
 */
fun computeTopStartBarSizeDp(
    availableWidthDp: Float,
    chipWidthsDp: List<Float>? = null,
    chipHeightDp: Float = 48f,
    spacingDp: Float = 6f,
    isTabletViewport: Boolean = false,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    singleRow: Boolean = !isTabletViewport,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
): Pair<Float, Float> {
    val resolvedChipWidths = chipWidthsDp ?: estimateDefaultTopStartChipWidthsDp(
        isTabletViewport = isTabletViewport,
        densityProfile = densityProfile,
        fontScale = fontScale,
        clockDisplayMode = clockDisplayMode,
    )
    if (resolvedChipWidths.isEmpty() || availableWidthDp <= 0f) return 0f to 0f
    if (singleRow) {
        val totalWidth = resolvedChipWidths.sum() + (resolvedChipWidths.size - 1).coerceAtLeast(0) * spacingDp
        return totalWidth.coerceAtMost(availableWidthDp) to chipHeightDp
    }
    var rowCount = 1
    var currentRowWidth = 0f
    var maxRowWidth = 0f
    for (chipWidth in resolvedChipWidths) {
        val nextWidth = if (currentRowWidth == 0f) chipWidth else currentRowWidth + spacingDp + chipWidth
        if (currentRowWidth > 0f && nextWidth > availableWidthDp) {
            maxRowWidth = maxOf(maxRowWidth, currentRowWidth)
            rowCount++
            currentRowWidth = chipWidth
        } else {
            currentRowWidth = nextWidth
        }
    }
    maxRowWidth = maxOf(maxRowWidth, currentRowWidth).coerceAtMost(availableWidthDp)
    val totalHeight = rowCount * chipHeightDp + (rowCount - 1).coerceAtLeast(0) * spacingDp
    return maxRowWidth to totalHeight
}

fun solveDefaultHopItineraryBounds(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    hudTopClearance: Float,
    extraHorizontalInset: Float,
    trailingOcclusionWidthDp: Float,
    bannerActive: Boolean,
    bannerHeightDp: Float,
    bannerLayout: TopBannerSlotLayout,
    hopItineraryScale: Float,
    hopItineraryWidthDp: Float?,
    hopItineraryHeightDp: Float,
): HudRect {
    val hopTop = computeHopItineraryTopClearance(
        hudTopClearance = hudTopClearance.dp,
        bannerActive = bannerActive,
        measuredBannerHeight = if (bannerActive) bannerHeightDp.dp else 0.dp,
    ).value
    val hopBaseStart = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + extraHorizontalInset
    val hopStart = maxOf(hopBaseStart, bannerLayout.startPaddingDp.value)
    val hopEnd = maxOf(hopBaseStart, bannerLayout.endPaddingDp.value, trailingOcclusionWidthDp)
    val hopClearSpan = (viewportWidthDp - hopStart - hopEnd).coerceAtLeast(0f)
    val hopMaxWidth = computeHopItineraryPillMaxWidth(
        maxWidth = bannerLayout.maxWidthDp,
        scale = hopItineraryScale,
    ).value
    val hopWidth = (hopItineraryWidthDp ?: hopMaxWidth).coerceIn(0f, minOf(hopClearSpan, hopMaxWidth))
    val hopLeft = hopStart + ((hopClearSpan - hopWidth).coerceAtLeast(0f) * 0.5f)
    val hopHeight = hopItineraryHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
    return HudRect(
        left = hopLeft,
        top = hopTop,
        right = (hopLeft + hopWidth).coerceAtMost(viewportWidthDp),
        bottom = (hopTop + hopHeight).coerceAtMost(viewportHeightDp),
    )
}

fun solveDefaultPerfLagBounds(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    zenMode: Boolean,
    measuredTopHudHeight: Dp,
    topEndBottomDp: Float,
    topStartEndPadding: Float,
    perfLagStartPad: Float,
    perfLagAvailableWidth: Float,
    extraTop: Float,
    hudTopClearance: Float,
    bannerActive: Boolean,
    bannerHeightDp: Float,
    bannerLayout: TopBannerSlotLayout,
    hopItineraryActive: Boolean,
    hopItineraryHeightDp: Float,
    resolvedBottomReserved: Float,
    perfLagHeightDp: Float?,
): HudRect {
    val perfLagTop = computePerfLagTopOffsetDp(
        showTopEssentialsBar = !zenMode,
        measuredTopEssentialsHeightDp = measuredTopHudHeight,
        measuredTopEndHeightDp = topEndBottomDp.dp,
        viewportWidthDp = viewportWidthDp.dp,
        topStartEndPadding = topStartEndPadding.dp,
        startPadding = perfLagStartPad.dp,
        extraHudPadTop = extraTop.dp,
        clearTopCenterStack = !bannerLayout.leadingClearedHorizontally,
        hudTopClearanceDp = hudTopClearance.dp,
        bannerActive = bannerActive,
        measuredBannerHeightDp = if (bannerActive) bannerHeightDp.dp else 0.dp,
        hopItineraryActive = hopItineraryActive,
        measuredHopItineraryHeightDp = if (hopItineraryActive) hopItineraryHeightDp.dp else 0.dp,
    ).value
    val maxPerfHeight = computePerfOverlayMaxHeightDp(
        viewportHeightDp = viewportHeightDp.dp,
        topOffsetDp = perfLagTop.dp,
        bottomClearanceDp = resolvedBottomReserved.dp,
    ).value
    val resolvedPerfHeight = (perfLagHeightDp ?: maxPerfHeight).coerceIn(HUD_MIN_TOUCH_TARGET.value, maxPerfHeight)
    return HudRect(
        left = perfLagStartPad,
        top = perfLagTop,
        right = (perfLagStartPad + perfLagAvailableWidth).coerceAtMost(viewportWidthDp),
        bottom = (perfLagTop + resolvedPerfHeight).coerceAtMost(viewportHeightDp),
    )
}

/**
 * Pure JVM-testable 2D geometry solver for the top HUD region (top-start essentials bar,
 * top-end controls including MCP Kill Switch and Zen toggle, top-center priority banner,
 * default-slot `HOP_ITINERARY` pill, default-slot `PERF_LAG` telemetry overlay, and top-end
 * minimap).
 */
fun WorldHudSlotLayout.solveTopSlots(
    viewportWidthDp: Float,
    viewportHeightDp: Float = 844f,
    zenMode: Boolean = false,
    mcpKillSwitchVisible: Boolean = false,
    mcpKillSwitchWidthDp: Float = 112f,
    topStartContentHeightDp: Float? = null,
    bannerActive: Boolean = false,
    bannerHeightDp: Float = 56f,
    minimapVisible: Boolean = false,
    bottomReservedHeightDp: Float? = null,
    trailingOcclusionWidthDp: Float = 0f,
    layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    isPanned: Boolean = false,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    perfLagVisible: Boolean = false,
    perfLagHeightDp: Float? = null,
    hopItineraryActive: Boolean = false,
    hopItineraryHeightDp: Float = HUD_MIN_TOP_BANNER_HEIGHT.value,
    hopItineraryWidthDp: Float? = null,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
): WorldHudTopLayoutGeometry {
    val normalizedLayout = layoutSettings.normalized()
    val extraH = normalizedLayout.overlayExtraHorizontalInsetDp.toFloat()
    val extraTop = normalizedLayout.overlayExtraTopInsetDp.toFloat()
    val isCompactPhone = viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH.value
    val densityTokens = LookResolver.densityTokensFor(densityProfile)
    val topEssentialsInsets = resolveTopEssentialsContainerInsets(
        densityTokens = densityTokens,
        extraHudPadH = extraH.dp,
        extraHudPadTop = extraTop.dp,
    )
    val edgeMargin = topEssentialsInsets.startPadding.value
    val topMargin = topEssentialsInsets.topPadding.value
    val topEssentialsChipMinHeight = computeScaledTouchTargetDp(
        scale = normalizedLayout.topEssentialsScale,
    ).value
    val topEndContentWidth = buildList {
        if (mcpKillSwitchVisible) add(mcpKillSwitchWidthDp.coerceAtLeast(topEssentialsChipMinHeight))
        if (zenMode) {
            add(topEssentialsChipMinHeight) // MasterAudioMuteButton
            add(topEssentialsChipMinHeight) // NotificationBellButton
        }
        add(topEssentialsChipMinHeight) // world_zen_toggle
    }.let { widths ->
        widths.sum() + (widths.size - 1).coerceAtLeast(0) * 8f
    }
    val topEndFootprintFromRight = topEndContentWidth + edgeMargin
    val topEndBounds = HudRect(
        left = (viewportWidthDp - edgeMargin - topEndContentWidth).coerceAtLeast(0f),
        top = topMargin,
        right = (viewportWidthDp - edgeMargin).coerceAtLeast(0f),
        bottom = topMargin + topEssentialsChipMinHeight,
    )

    val topStartEndPadding = computeHudTopStartEndPadding(
        measuredTopEndWidth = topEndFootprintFromRight.dp,
    ).value
    val effectiveTopStartEndPadding = maxOf(topStartEndPadding, trailingOcclusionWidthDp)
    val topStartAvailableWidth = (viewportWidthDp - effectiveTopStartEndPadding - edgeMargin).coerceAtLeast(0f)
    val isTabletViewport = isTabletHudViewport(
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
    )
    val topEssentialsSpacing = computeScaledHudSpacingDp(
        baseSpacing = 6.dp,
        scale = normalizedLayout.topEssentialsScale,
    ).value
    val singleRowTopEssentials = shouldUseSingleRowTopEssentials(
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
        isTabletViewport = isTabletViewport,
        isCompactPhone = isCompactPhone,
        topEssentialsScale = normalizedLayout.topEssentialsScale,
        effectiveFontScale = fontScale,
        densityProfile = densityProfile,
        clockDisplayMode = clockDisplayMode,
        availableTopStartWidthDp = topStartAvailableWidth.dp,
        chipSpacingDp = topEssentialsSpacing.dp,
    )
    val (computedTopStartWidth, computedTopStartHeight) = computeTopStartBarSizeDp(
        availableWidthDp = topStartAvailableWidth,
        chipHeightDp = topEssentialsChipMinHeight,
        spacingDp = topEssentialsSpacing,
        isTabletViewport = isTabletViewport,
        densityProfile = densityProfile,
        fontScale = fontScale,
        singleRow = singleRowTopEssentials,
        clockDisplayMode = clockDisplayMode,
    )
    val scaledTopContentHeight = if (topStartContentHeightDp != null) {
        (topStartContentHeightDp * normalizedLayout.topEssentialsScale)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    } else {
        computedTopStartHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    }
    val topStartBounds = if (zenMode) {
        null
    } else {
        HudRect(
            left = edgeMargin,
            top = topMargin,
            right = (viewportWidthDp - topStartEndPadding).coerceAtLeast(edgeMargin),
            bottom = topMargin + scaledTopContentHeight,
        )
    }

    val measuredTopHudHeight = if (zenMode) 0.dp else (topMargin + scaledTopContentHeight).dp
    val hudTopClearance = computeHudTopClearance(
        measuredTopHudHeight = measuredTopHudHeight,
        minTopBarHeight = HUD_MIN_TOP_BAR_HEIGHT + extraTop.dp,
    ).value

    val minimapBudgetPreview = computeMinimapBudget(
        viewportWidthDp = viewportWidthDp.dp,
        availableHeightDp = viewportHeightDp.dp,
        scale = normalizedLayout.minimapScale,
        extraHorizontalInsetDp = extraH.dp,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
    )

    val perfLagStartPad = 8f + extraH
    val perfLagBelowTopEnd = shouldOffsetPerfLagBelowTopEnd(
        showTopEssentialsBar = !zenMode,
        viewportWidthDp = viewportWidthDp.dp,
        topStartEndPadding = topStartEndPadding.dp,
        startPadding = perfLagStartPad.dp,
    )
    val perfLagEndPadding = if (perfLagBelowTopEnd) {
        maxOf(perfLagStartPad, trailingOcclusionWidthDp)
    } else {
        maxOf(topStartEndPadding, trailingOcclusionWidthDp)
    }
    val perfLagAvailableWidth = computeTopStartAvailableWidth(
        viewportWidthDp = viewportWidthDp.dp,
        topStartEndPadding = perfLagEndPadding.dp,
        startPadding = perfLagStartPad.dp,
        perfOverlayScale = normalizedLayout.perfOverlayScale,
    ).value
    val perfLagActiveInDefaultSlot = perfLagVisible && !zenMode
    val hopItineraryActiveInDefaultSlot = hopItineraryActive && !zenMode
    val leadingOcclusionWidthDp = if (perfLagActiveInDefaultSlot) {
        (perfLagStartPad + perfLagAvailableWidth + HUD_SLOT_HORIZONTAL_GUTTER.value).dp
    } else {
        0.dp
    }
    val bannerEdgeMargin = 12f
    val bannerLayout = computeTopBannerSlotLayout(
        viewportWidthDp = viewportWidthDp.dp,
        minimapVisible = minimapVisible && !zenMode,
        minimapWidthDp = minimapBudgetPreview.widthDp,
        minimapEndPadding = (10f + extraH).dp,
        edgeMargin = bannerEdgeMargin.dp,
        trailingOcclusionWidthDp = trailingOcclusionWidthDp.dp,
        leadingOcclusionWidthDp = leadingOcclusionWidthDp,
    )

    val bannerBounds = if (bannerActive) {
        val bannerStart = bannerLayout.startPaddingDp.value
        val clearSpanEnd = (viewportWidthDp - bannerLayout.endPaddingDp.value).coerceAtLeast(bannerStart)
        val clearSpanWidth = (clearSpanEnd - bannerStart).coerceAtLeast(0f)
        val bannerWidth = bannerLayout.maxWidthDp.value.coerceIn(0f, clearSpanWidth)
        val bannerLeft = bannerStart + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
        HudRect(
            left = bannerLeft,
            top = hudTopClearance,
            right = bannerLeft + bannerWidth,
            bottom = hudTopClearance + bannerHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value),
        )
    } else {
        null
    }

    val hopItineraryBounds = if (hopItineraryActiveInDefaultSlot) {
        solveDefaultHopItineraryBounds(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            hudTopClearance = hudTopClearance,
            extraHorizontalInset = extraH,
            trailingOcclusionWidthDp = trailingOcclusionWidthDp,
            bannerActive = bannerActive,
            bannerHeightDp = bannerHeightDp,
            bannerLayout = bannerLayout,
            hopItineraryScale = normalizedLayout.hopItineraryScale,
            hopItineraryWidthDp = hopItineraryWidthDp,
            hopItineraryHeightDp = hopItineraryHeightDp,
        )
    } else {
        null
    }

    val resolvedBottomReserved = bottomReservedHeightDp ?: run {
        val bottom = solveBottomSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            layoutSettings = normalizedLayout,
        )
        val rightBottomTop = minOf(bottom.movementPadBounds.top, bottom.actionClusterBounds.top)
        (viewportHeightDp - rightBottomTop).coerceAtLeast(0f)
    }

    val perfLagBounds = if (perfLagActiveInDefaultSlot) {
        solveDefaultPerfLagBounds(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            zenMode = zenMode,
            measuredTopHudHeight = measuredTopHudHeight,
            topEndBottomDp = topEndBounds.bottom,
            topStartEndPadding = topStartEndPadding,
            perfLagStartPad = perfLagStartPad,
            perfLagAvailableWidth = perfLagAvailableWidth,
            extraTop = extraTop,
            hudTopClearance = hudTopClearance,
            bannerActive = bannerActive,
            bannerHeightDp = bannerHeightDp,
            bannerLayout = bannerLayout,
            hopItineraryActive = hopItineraryActiveInDefaultSlot,
            hopItineraryHeightDp = hopItineraryHeightDp,
            resolvedBottomReserved = resolvedBottomReserved,
            perfLagHeightDp = perfLagHeightDp,
        )
    } else {
        null
    }

    var minimapCollapsedToPill = false
    val minimapBounds = if (minimapVisible && !zenMode) {
        val minimapTop = computeMinimapTopClearance(
            hudTopClearance = hudTopClearance.dp,
            measuredBannerHeight = if (bannerActive) bannerHeightDp.dp else 0.dp,
            isCompactPhone = isCompactPhone,
            bannerActive = bannerActive,
            hopItineraryActive = hopItineraryActiveInDefaultSlot,
            measuredHopItineraryHeight = if (hopItineraryActiveInDefaultSlot) hopItineraryHeightDp.dp else 0.dp,
        ).value
        val availableMinimapHeight = (viewportHeightDp - resolvedBottomReserved - HUD_SLOT_VERTICAL_GUTTER.value - minimapTop)
            .coerceAtLeast(0f)
        val budget = computeMinimapBudget(
            viewportWidthDp = viewportWidthDp.dp,
            availableHeightDp = availableMinimapHeight.dp,
            scale = normalizedLayout.minimapScale,
            extraHorizontalInsetDp = extraH.dp,
            isPanned = isPanned,
            fontScale = fontScale,
            largeTypeEnabled = largeTypeEnabled,
            densityTokens = densityTokens,
        )
        minimapCollapsedToPill = budget.collapsedToPill
        val right = (viewportWidthDp - (10f + extraH)).coerceAtLeast(budget.widthDp.value)
        HudRect(
            left = (right - budget.widthDp.value).coerceAtLeast(0f),
            top = minimapTop,
            right = right.coerceAtMost(viewportWidthDp),
            bottom = (minimapTop + budget.totalHeightDp.value).coerceAtMost(viewportHeightDp),
        )
    } else {
        null
    }

    return WorldHudTopLayoutGeometry(
        topStartBounds = topStartBounds,
        topEndBounds = topEndBounds,
        bannerBounds = bannerBounds,
        minimapBounds = minimapBounds,
        minimapCollapsedToPill = minimapCollapsedToPill,
        topStartContentWidthDp = if (zenMode) 0f else computedTopStartWidth,
        perfLagBounds = perfLagBounds,
        hopItineraryBounds = hopItineraryBounds,
    )
}

/**
 * Pure JVM-testable 2D geometry solver for the bottom thumb zone (movement pad, opposing action
 * cluster, seated Stand band, and bottom chat bar) across [ThumbstickPlacement] modes and
 * per-cluster 2D scale factors.
 */
fun WorldHudSlotLayout.solveBottomSlots(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    placement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    useDpad: Boolean = false,
    movementPadRevealed: Boolean = true,
    isSeated: Boolean = false,
    isGroundSitting: Boolean = false,
    isFlying: Boolean = false,
    hasWornHud: Boolean = false,
    hudAdjustActive: Boolean = false,
    chatBarVisible: Boolean = true,
    postureExpanded: Boolean = false,
    layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    trailingDrawerClearanceDp: Float = 0f,
    hasDesktopTaskbar: Boolean = false,
): WorldHudBottomLayoutGeometry {
    val normalizedLayout = layoutSettings.normalized()
    val extraH = normalizedLayout.overlayExtraHorizontalInsetDp.toFloat()
    val extraBottom = normalizedLayout.overlayExtraBottomInsetDp.toFloat()
    val hudWindowClass = classifyLinkpointWindowClass(
        widthDp = viewportWidthDp,
        heightDp = viewportHeightDp,
    )
    val effectiveOneHanded = resolveEffectiveOneHandedHudMode(
        requestedMode = normalizedLayout.oneHandedMode,
        windowClass = hudWindowClass,
    )
    val isCompactPhone = hudWindowClass.isCompactPhone
    val isTabletViewport = hudWindowClass.useTabletHud
    val compactActionRows = viewportWidthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
    val slots = resolve(placement, effectiveOneHanded)
    val edgePadding = 12f + extraH
    val endEdgePadding = maxOf(edgePadding, trailingDrawerClearanceDp)
    val chatBarHeight = computeScaledTouchTargetDp(scale = normalizedLayout.chatBarScale).value
    val stackedHudBottomClearance = if (chatBarVisible) {
        chatBarHeight + 14f + extraBottom + HUD_SLOT_VERTICAL_GUTTER.value
    } else {
        HUD_HIDDEN_BOTTOM_CLEARANCE.value + extraBottom
    }

    val chatBarBounds = if (chatBarVisible) {
        val chatWidth = computeChatBarMaxWidthDp(
            viewportWidthDp = viewportWidthDp.dp,
            viewportHeightDp = viewportHeightDp.dp,
            scale = normalizedLayout.chatBarScale,
            extraHorizontalInsetDp = extraH.dp,
            hasDesktopTaskbar = hasDesktopTaskbar,
            desktopCameraHudScale = normalizedLayout.desktopCameraHudScale,
        ).value
        val chatLeft = ((viewportWidthDp - chatWidth) * 0.5f).coerceAtLeast(0f)
        val chatBottom = (viewportHeightDp - (6f + extraBottom)).coerceAtLeast(chatBarHeight)
        HudRect(
            left = chatLeft,
            top = (chatBottom - (chatBarHeight + 4f)).coerceAtLeast(0f),
            right = (chatLeft + chatWidth).coerceAtMost(viewportWidthDp),
            bottom = chatBottom.coerceAtMost(viewportHeightDp),
        )
    } else {
        null
    }

    val availableHorizontalSpan = (
        viewportWidthDp - edgePadding - endEdgePadding - HUD_SLOT_HORIZONTAL_GUTTER.value
        ).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value * 2f)

    val joystickDiameter = computeJoystickDiameter(
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
        scale = normalizedLayout.movementPadScale,
        extraHorizontalInsetDp = extraH.dp,
        extraBottomInsetDp = extraBottom.dp,
    )
    val joystickDiameterPx = joystickDiameter.value
    val dpadButtonSize = computeDpadButtonSizeDp(
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
        scale = normalizedLayout.movementPadScale,
        extraHorizontalInsetDp = extraH.dp,
        extraBottomInsetDp = extraBottom.dp,
    ).value
    val dpadSpan = dpadButtonSize * 3f + 8f
    val (toolbarWidth, toolbarHeight) = computeMovementToolbarSizeDp(
        isNarrowToolbar = compactActionRows,
        useDpad = useDpad,
        autoHideWhenIdle = slots.autoHideWhenIdle,
        isTabletViewport = isTabletViewport,
        scale = normalizedLayout.movementPadScale,
        maxWidthDp = (availableHorizontalSpan * 0.5f).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value),
    )
    val padToolbarSpacing = computeScaledHudSpacingDp(
        baseSpacing = 6.dp,
        scale = normalizedLayout.movementPadScale,
    ).value
    val rawPadSize = when {
        slots.autoHideWhenIdle && !movementPadRevealed -> {
            val revealBtn = computeScaledTouchTargetDp(scale = normalizedLayout.movementPadScale).value
            revealBtn to revealBtn
        }

        useDpad -> maxOf(dpadSpan, toolbarWidth) to (toolbarHeight + padToolbarSpacing + dpadSpan)

        else -> maxOf(joystickDiameterPx, toolbarWidth) to (toolbarHeight + padToolbarSpacing + joystickDiameterPx)
    }

    // Opposing action cluster width & height.
    // When standing on the ground (!isSeated && !isFlying), Jump/Crouch/Sit collapse behind the
    // single posture expander on the Cam/Fly row until expanded; flying expands Up/Down automatically.
    val showVerticalRow = !isSeated && (isFlying || postureExpanded)
    val showSitChip = !isGroundSitting && !isFlying && (isSeated || postureExpanded)
    val actionScale = normalizedLayout.actionClusterScale
    val actionRowHeight = computeScaledTouchTargetDp(scale = actionScale).value
    val actionRowSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionScale).value
    val scaledActionWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = compactActionRows,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudAdjustActive,
        postureExpanded = postureExpanded,
        actionClusterScale = actionScale,
    ).value
    val rawActionSize = if (compactActionRows) {
        // Narrow phone (< 430dp): max 2-3 compact controls per row (<= 166dp wide at 1.0x) and worn-HUD scale/pan collapsed behind Adjust HUD
        var rows = 1 // [Cam, Fly, Posture] when standing, [Cam, Fly] when flying, or [Cam] when seated
        if (showSitChip || hasWornHud) rows++ // [Sit, HUD]
        if (showVerticalRow) rows++ // [Jump/Up, Crouch/Down]
        if (hasWornHud) {
            rows++ // [Adjust HUD]
            if (hudAdjustActive) {
                rows += 2 // compact 2x2 scale/pan/reset rows
            }
        }
        scaledActionWidth to (rows * actionRowHeight + (rows - 1).coerceAtLeast(0) * actionRowSpacing)
    } else {
        // Wide viewport (>= 430dp): single row of Cam/Fly/Posture (+ optional Sit/HUD)
        var rows = 1
        if (showVerticalRow) rows++
        if (hasWornHud) rows++
        scaledActionWidth to (rows * actionRowHeight + (rows - 1).coerceAtLeast(0) * actionRowSpacing)
    }

    // Clamp combined movement-pad + action-cluster widths against availableHorizontalSpan so they never overlap.
    val (padWidth, actionWidth) = if (rawPadSize.first + rawActionSize.first <= availableHorizontalSpan) {
        rawPadSize.first to rawActionSize.first
    } else {
        val clampedPadW = rawPadSize.first.coerceAtMost(
            (availableHorizontalSpan - minOf(rawActionSize.first, availableHorizontalSpan * 0.5f))
                .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value),
        )
        val clampedActionW = (availableHorizontalSpan - clampedPadW)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
            .coerceAtMost(rawActionSize.first)
        clampedPadW to clampedActionW
    }
    val leftClusterWidth = if (slots.movementPadHorizontalAlignment == Alignment.Start) {
        padWidth
    } else {
        actionWidth
    }
    val rightClusterWidth = if (slots.movementPadHorizontalAlignment == Alignment.Start) {
        actionWidth
    } else {
        padWidth
    }
    val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
        viewportWidthDp = viewportWidthDp.dp,
        viewportHeightDp = viewportHeightDp.dp,
        chatBarVisible = chatBarVisible,
        chatBarWidthDp = (chatBarBounds?.width ?: 0f).dp,
        leftClusterWidthDp = leftClusterWidth.dp,
        rightClusterWidthDp = rightClusterWidth.dp,
        startEdgePaddingDp = edgePadding.dp,
        endEdgePaddingDp = endEdgePadding.dp,
    )
    val sideClusterBottomClearance = if (inlineBottomRow) {
        HUD_HIDDEN_BOTTOM_CLEARANCE.value + extraBottom
    } else {
        stackedHudBottomClearance
    }
    val bottomY = (viewportHeightDp - sideClusterBottomClearance).coerceAtLeast(0f)
    val maxClusterHeight = (bottomY - HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    val padHeight = rawPadSize.second.coerceAtMost(maxClusterHeight)
    val actionHeight = rawActionSize.second.coerceAtMost(maxClusterHeight)

    val movementPadBounds = if (slots.movementPadHorizontalAlignment == Alignment.Start) {
        HudRect(
            left = edgePadding,
            top = (bottomY - padHeight).coerceAtLeast(0f),
            right = edgePadding + padWidth,
            bottom = bottomY,
        )
    } else {
        HudRect(
            left = (viewportWidthDp - endEdgePadding - padWidth).coerceAtLeast(0f),
            top = (bottomY - padHeight).coerceAtLeast(0f),
            right = viewportWidthDp - endEdgePadding,
            bottom = bottomY,
        )
    }

    val actionClusterBounds = if (slots.isOneHandedActive) {
        val stackedBottom = (movementPadBounds.top - HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(actionHeight)
        if (slots.camFlyHorizontalAlignment == Alignment.End) {
            HudRect(
                left = (viewportWidthDp - endEdgePadding - actionWidth).coerceAtLeast(0f),
                top = (stackedBottom - actionHeight).coerceAtLeast(0f),
                right = viewportWidthDp - endEdgePadding,
                bottom = stackedBottom,
            )
        } else {
            HudRect(
                left = edgePadding,
                top = (stackedBottom - actionHeight).coerceAtLeast(0f),
                right = edgePadding + actionWidth,
                bottom = stackedBottom,
            )
        }
    } else if (slots.camFlyHorizontalAlignment == Alignment.End) {
        HudRect(
            left = (viewportWidthDp - endEdgePadding - actionWidth).coerceAtLeast(0f),
            top = (bottomY - actionHeight).coerceAtLeast(0f),
            right = viewportWidthDp - endEdgePadding,
            bottom = bottomY,
        )
    } else {
        HudRect(
            left = edgePadding,
            top = (bottomY - actionHeight).coerceAtLeast(0f),
            right = edgePadding + actionWidth,
            bottom = bottomY,
        )
    }

    val standBottomPadding = computeBottomCenterBandBottomPadding(
        hudBottomClearance = stackedHudBottomClearance.dp,
        measuredMovementPadHeight = padHeight.dp,
        measuredActionClusterHeight = actionHeight.dp,
        isCompactPhone = isCompactPhone,
        bottomClustersVisible = true,
        viewportWidthDp = viewportWidthDp.dp,
        measuredMovementPadWidth = padWidth.dp,
        measuredActionClusterWidth = actionWidth.dp,
        clusterEdgePadding = edgePadding.dp,
        trailingOcclusionWidthDp = trailingDrawerClearanceDp.dp,
    ).value

    val standButtonBounds = if (isSeated) {
        val standWidth = 128f
        val standHeight = 48f
        val innerBandWidth = (viewportWidthDp - edgePadding - endEdgePadding).coerceIn(0f, 480f)
        val outerBandWidth = edgePadding + innerBandWidth + endEdgePadding
        val outerBandLeft = (viewportWidthDp - outerBandWidth) * 0.5f
        val standLeft = outerBandLeft + edgePadding + (innerBandWidth - standWidth) * 0.5f
        val standBottom = (viewportHeightDp - standBottomPadding).coerceAtLeast(standHeight)
        HudRect(
            left = standLeft,
            top = (standBottom - standHeight).coerceAtLeast(0f),
            right = standLeft + standWidth,
            bottom = standBottom,
        )
    } else {
        null
    }

    return WorldHudBottomLayoutGeometry(
        movementPadBounds = movementPadBounds,
        actionClusterBounds = actionClusterBounds,
        standButtonBounds = standButtonBounds,
        chatBarBounds = chatBarBounds,
        standButtonBottomPaddingDp = standBottomPadding,
        compactActionRows = compactActionRows,
        joystickDiameterDp = joystickDiameter.value,
    )
}
