package app.linkpoint.viewer.ui

import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.effectiveFontScale
import kotlin.math.floor

/** Pure slot coordinator for mirroring bottom thumb-zone controls across [ThumbstickPlacement] and [OneHandedHudMode] modes. */
object WorldHudSlotLayout {
    fun resolve(
        placement: ThumbstickPlacement,
        oneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    ): WorldHudBottomSlots = when (oneHandedMode) {
        OneHandedHudMode.LEFT_THUMB -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomStart,
            movementPadHorizontalAlignment = Alignment.Start,
            camFlyAlignment = Alignment.BottomStart,
            camFlyHorizontalAlignment = Alignment.Start,
            autoHideWhenIdle = false,
            oneHandedMode = OneHandedHudMode.LEFT_THUMB,
            physicalMovementPadAlignment = AbsoluteAlignment.BottomLeft,
            physicalMovementPadHorizontalAlignment = AbsoluteAlignment.Left,
            physicalCamFlyAlignment = AbsoluteAlignment.BottomLeft,
            physicalCamFlyHorizontalAlignment = AbsoluteAlignment.Left,
        )

        OneHandedHudMode.RIGHT_THUMB -> WorldHudBottomSlots(
            movementPadAlignment = Alignment.BottomEnd,
            movementPadHorizontalAlignment = Alignment.End,
            camFlyAlignment = Alignment.BottomEnd,
            camFlyHorizontalAlignment = Alignment.End,
            autoHideWhenIdle = false,
            oneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            physicalMovementPadAlignment = AbsoluteAlignment.BottomRight,
            physicalMovementPadHorizontalAlignment = AbsoluteAlignment.Right,
            physicalCamFlyAlignment = AbsoluteAlignment.BottomRight,
            physicalCamFlyHorizontalAlignment = AbsoluteAlignment.Right,
        )

        OneHandedHudMode.OFF -> when (placement) {
            ThumbstickPlacement.LEFT -> WorldHudBottomSlots(
                movementPadAlignment = Alignment.BottomStart,
                movementPadHorizontalAlignment = Alignment.Start,
                camFlyAlignment = Alignment.BottomEnd,
                camFlyHorizontalAlignment = Alignment.End,
                autoHideWhenIdle = false,
            )

            ThumbstickPlacement.RIGHT -> WorldHudBottomSlots(
                movementPadAlignment = Alignment.BottomEnd,
                movementPadHorizontalAlignment = Alignment.End,
                camFlyAlignment = Alignment.BottomStart,
                camFlyHorizontalAlignment = Alignment.Start,
                autoHideWhenIdle = false,
            )

            ThumbstickPlacement.AUTO_HIDE -> WorldHudBottomSlots(
                movementPadAlignment = Alignment.BottomStart,
                movementPadHorizontalAlignment = Alignment.Start,
                camFlyAlignment = Alignment.BottomEnd,
                camFlyHorizontalAlignment = Alignment.End,
                autoHideWhenIdle = true,
            )
        }
    }

    /**
     * Pure JVM-testable 2D geometry solver for the top HUD region (top-start essentials bar,
     * top-end controls including MCP Kill Switch and Zen toggle, top-center priority banner,
     * default-slot `HOP_ITINERARY` pill, default-slot `PERF_LAG` telemetry overlay, and top-end
     * minimap).
     */
    fun solveTopSlots(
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
        val topEndContentWidth = buildList {
            if (mcpKillSwitchVisible) add(mcpKillSwitchWidthDp)
            if (zenMode) {
                add(48f) // MasterAudioMuteButton
                add(48f) // NotificationBellButton
            }
            add(48f) // world_zen_toggle
        }.let { widths ->
            widths.sum() + (widths.size - 1).coerceAtLeast(0) * 8f
        }
        val topEndFootprintFromRight = topEndContentWidth + edgeMargin
        val topEndBounds = HudRect(
            left = (viewportWidthDp - edgeMargin - topEndContentWidth).coerceAtLeast(0f),
            top = topMargin,
            right = (viewportWidthDp - edgeMargin).coerceAtLeast(0f),
            bottom = topMargin + 48f,
        )

        val topStartEndPadding = computeHudTopStartEndPadding(
            measuredTopEndWidth = topEndFootprintFromRight.dp,
        ).value
        val topStartAvailableWidth = (viewportWidthDp - topStartEndPadding - edgeMargin).coerceAtLeast(0f)
        val isTabletViewport = isTabletHudViewport(
            viewportWidthDp = viewportWidthDp.dp,
            viewportHeightDp = viewportHeightDp.dp,
        )
        val topEssentialsChipMinHeight = computeScaledTouchTargetDp(
            scale = normalizedLayout.topEssentialsScale,
        ).value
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
        )
        val (computedTopStartWidth, computedTopStartHeight) = computeTopStartBarSizeDp(
            availableWidthDp = topStartAvailableWidth,
            chipHeightDp = topEssentialsChipMinHeight,
            spacingDp = topEssentialsSpacing,
            isTabletViewport = isTabletViewport,
            densityProfile = densityProfile,
            fontScale = fontScale,
            singleRow = singleRowTopEssentials,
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
    fun solveBottomSlots(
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

    /**
     * Pure JVM-testable geometry solver for the one-handed thumb-arc HUD layout on compact
     * portrait phones.
     *
     * Returns `null` when one-handed mode is `OFF` or suspended by window posture/orientation
     * (landscape phone, tablet, foldable book/tabletop, desktop floaters, or 2D layout edit mode).
     */
    fun solveOneHandedSlots(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        layoutSettings: HudOverlayLayoutSettings,
        posture: WindowPostureState = WindowPostureState.FLAT,
        desktopFloatersEnabled: Boolean = false,
        hud2dEditLayoutMode: Boolean = false,
        useDpad: Boolean = false,
        isSeated: Boolean = false,
        isGroundSitting: Boolean = false,
        isFlying: Boolean = false,
        hasWornHud: Boolean = false,
        hudAdjustActive: Boolean = false,
        chatBarVisible: Boolean = true,
        bannerActive: Boolean = false,
        bannerHeightDp: Float = 56f,
        mcpKillSwitchVisible: Boolean = false,
        zenMode: Boolean = false,
        showTopEssentialsBar: Boolean = true,
        releaseKeysVisible: Boolean = false,
        systemTopInsetDp: Float = 0f,
        systemBottomInsetDp: Float = 0f,
    ): WorldHudOneHandedLayoutGeometry? {
        val normalizedLayout = layoutSettings.normalized()
        val windowClass = classifyLinkpointWindowClass(
            widthDp = viewportWidthDp,
            heightDp = viewportHeightDp,
            posture = posture,
            desktopFloatersEnabled = desktopFloatersEnabled,
        )
        val effectiveMode = resolveEffectiveOneHandedHudMode(
            requestedMode = normalizedLayout.oneHandedMode,
            windowClass = windowClass,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
        )
        if (!effectiveMode.isActive) return null

        val extraH = normalizedLayout.overlayExtraHorizontalInsetDp.toFloat()
        val extraBottom = normalizedLayout.overlayExtraBottomInsetDp.toFloat()
        val edgePadding = 12f + extraH
        val safeTopInset = systemTopInsetDp.coerceAtLeast(0f)
        val safeBottomInset = systemBottomInsetDp.coerceAtLeast(0f)
        val usableBottomY = (viewportHeightDp - safeBottomInset).coerceAtLeast(0f)

        val chatBarHeight = computeScaledTouchTargetDp(scale = normalizedLayout.chatBarScale).value
        val chatBarBounds = if (chatBarVisible && !zenMode) {
            val chatWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = viewportWidthDp.dp,
                viewportHeightDp = viewportHeightDp.dp,
                scale = normalizedLayout.chatBarScale,
                extraHorizontalInsetDp = extraH.dp,
                desktopCameraHudScale = normalizedLayout.desktopCameraHudScale,
            ).value
            val chatLeft = ((viewportWidthDp - chatWidth) * 0.5f).coerceAtLeast(edgePadding)
            val chatBottom = (usableBottomY - (6f + extraBottom)).coerceAtLeast(chatBarHeight)
            HudRect(
                left = chatLeft,
                top = (chatBottom - (chatBarHeight + 4f)).coerceAtLeast(safeTopInset),
                right = (chatLeft + chatWidth).coerceAtMost(viewportWidthDp - edgePadding),
                bottom = chatBottom.coerceAtMost(usableBottomY),
            )
        } else {
            null
        }

        val dockBottomClearance = if (chatBarBounds != null) {
            (usableBottomY - chatBarBounds.top) + HUD_SLOT_VERTICAL_GUTTER.value
        } else {
            HUD_HIDDEN_BOTTOM_CLEARANCE.value + extraBottom
        }
        val dockBottomY = (usableBottomY - dockBottomClearance).coerceAtLeast(safeTopInset)

        val availableHorizontalSpan = (viewportWidthDp - edgePadding * 2f)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value * 2f)
        val compactToolbar = viewportWidthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH.value
        val compactActionRows = true

        val joystickDiameter = computeJoystickDiameter(
            viewportWidthDp = viewportWidthDp.dp,
            viewportHeightDp = viewportHeightDp.dp,
            scale = normalizedLayout.movementPadScale,
            extraHorizontalInsetDp = extraH.dp,
            extraBottomInsetDp = extraBottom.dp,
        ).value
        val dpadButtonSize = computeDpadButtonSizeDp(
            viewportWidthDp = viewportWidthDp.dp,
            viewportHeightDp = viewportHeightDp.dp,
            scale = normalizedLayout.movementPadScale,
            extraHorizontalInsetDp = extraH.dp,
            extraBottomInsetDp = extraBottom.dp,
        ).value
        val dpadSpan = dpadButtonSize * 3f + 8f
        val (toolbarWidth, toolbarHeight) = computeMovementToolbarSizeDp(
            isNarrowToolbar = compactToolbar,
            useDpad = useDpad,
            autoHideWhenIdle = false,
            isTabletViewport = false,
            scale = normalizedLayout.movementPadScale,
            maxWidthDp = (availableHorizontalSpan * 0.55f).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value),
        )
        val padToolbarSpacing = computeScaledHudSpacingDp(
            baseSpacing = 6.dp,
            scale = normalizedLayout.movementPadScale,
        ).value
        val rawPadWidth = if (useDpad) maxOf(dpadSpan, toolbarWidth) else maxOf(joystickDiameter, toolbarWidth)
        val rawPadHeight = if (useDpad) toolbarHeight + padToolbarSpacing + dpadSpan else toolbarHeight + padToolbarSpacing + joystickDiameter

        val actionScale = normalizedLayout.actionClusterScale
        val actionRowHeight = computeScaledTouchTargetDp(scale = actionScale).value
        val actionRowSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = actionScale).value
        val showVerticalRow = !isSeated && isFlying
        val showSitChip = !isGroundSitting && !isFlying && isSeated
        var actionRows = 1
        if (showSitChip || hasWornHud) actionRows++
        if (showVerticalRow) actionRows++
        if (hasWornHud) {
            actionRows++ // Adjust HUD + lower-HUD offset toggle
            if (hudAdjustActive) actionRows += 2
        }
        val rawActionWidth = computeActionClusterFallbackWidthDp(
            compactActionRows = compactActionRows,
            isSeated = isSeated,
            isGroundSitting = isGroundSitting,
            isFlying = isFlying,
            hasWornHud = hasWornHud,
            hudAdjustActive = hudAdjustActive,
            actionClusterScale = actionScale,
        ).value
        val rawActionHeight = actionRows * actionRowHeight + (actionRows - 1).coerceAtLeast(0) * actionRowSpacing

        val maxOuterWidth = (availableHorizontalSpan - HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH.value - HUD_SLOT_HORIZONTAL_GUTTER.value)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
        val padWidth = rawPadWidth.coerceAtMost(maxOuterWidth)
        val actionWidth = rawActionWidth.coerceAtMost(maxOuterWidth)
        val outerStackWidth = maxOf(padWidth, actionWidth)

        val effectiveBannerReserve = if (bannerActive) {
            bannerHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
        } else {
            HUD_MIN_TOP_BANNER_HEIGHT.value
        }
        val utilityRailItemHeight = computeScaledTouchTargetDp(scale = normalizedLayout.topEssentialsScale).value
        val utilityRailSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = normalizedLayout.topEssentialsScale).value
        val utilityItemCount = computeOneHandedUtilityRailItemCount(
            zenMode = zenMode,
            showTopEssentialsBar = showTopEssentialsBar,
            mcpKillSwitchVisible = mcpKillSwitchVisible,
            releaseKeysVisible = releaseKeysVisible,
        )
        val utilityRailWidth = HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH.value
            .coerceAtMost((availableHorizontalSpan - outerStackWidth - HUD_SLOT_HORIZONTAL_GUTTER.value).coerceAtLeast(HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH.value))
        val maxRailHeight = (dockBottomY - safeTopInset - effectiveBannerReserve - HUD_SLOT_VERTICAL_GUTTER.value * 2f)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
        val utilityRailHeight = (utilityItemCount * utilityRailItemHeight + (utilityItemCount - 1).coerceAtLeast(0) * utilityRailSpacing)
            .coerceAtMost(maxRailHeight)

        val maxStackHeight = (dockBottomY - safeTopInset - effectiveBannerReserve - HUD_SLOT_VERTICAL_GUTTER.value * 2f)
            .coerceAtLeast(HUD_MIN_TOUCH_TARGET.value * 2f)
        val padHeight = rawPadHeight.coerceAtMost(maxStackHeight * 0.65f)
        val actionHeight = rawActionHeight.coerceAtMost((maxStackHeight - padHeight - HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value))

        val isRightThumb = effectiveMode == OneHandedHudMode.RIGHT_THUMB
        val movementPadBounds = if (isRightThumb) {
            HudRect(
                left = (viewportWidthDp - edgePadding - padWidth).coerceAtLeast(edgePadding),
                top = (dockBottomY - padHeight).coerceAtLeast(safeTopInset),
                right = viewportWidthDp - edgePadding,
                bottom = dockBottomY,
            )
        } else {
            HudRect(
                left = edgePadding,
                top = (dockBottomY - padHeight).coerceAtLeast(safeTopInset),
                right = (edgePadding + padWidth).coerceAtMost(viewportWidthDp - edgePadding),
                bottom = dockBottomY,
            )
        }

        val actionBottomY = (movementPadBounds.top - HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(safeTopInset + actionHeight)
        val actionClusterBounds = if (isRightThumb) {
            HudRect(
                left = (viewportWidthDp - edgePadding - actionWidth).coerceAtLeast(edgePadding),
                top = (actionBottomY - actionHeight).coerceAtLeast(safeTopInset),
                right = viewportWidthDp - edgePadding,
                bottom = actionBottomY,
            )
        } else {
            HudRect(
                left = edgePadding,
                top = (actionBottomY - actionHeight).coerceAtLeast(safeTopInset),
                right = (edgePadding + actionWidth).coerceAtMost(viewportWidthDp - edgePadding),
                bottom = actionBottomY,
            )
        }

        val utilityRailBounds = if (isRightThumb) {
            val railRight = (viewportWidthDp - edgePadding - outerStackWidth - HUD_SLOT_HORIZONTAL_GUTTER.value)
                .coerceAtLeast(edgePadding + utilityRailWidth)
            HudRect(
                left = (railRight - utilityRailWidth).coerceAtLeast(edgePadding),
                top = (dockBottomY - utilityRailHeight).coerceAtLeast(safeTopInset),
                right = railRight,
                bottom = dockBottomY,
            )
        } else {
            val railLeft = (edgePadding + outerStackWidth + HUD_SLOT_HORIZONTAL_GUTTER.value)
                .coerceAtMost((viewportWidthDp - edgePadding - utilityRailWidth).coerceAtLeast(edgePadding))
            HudRect(
                left = railLeft,
                top = (dockBottomY - utilityRailHeight).coerceAtLeast(safeTopInset),
                right = (railLeft + utilityRailWidth).coerceAtMost(viewportWidthDp - edgePadding),
                bottom = dockBottomY,
            )
        }

        val thumbDockTopY = if (zenMode) {
            utilityRailBounds.top
        } else {
            minOf(actionClusterBounds.top, utilityRailBounds.top)
        }

        val bannerBounds = if (bannerActive) {
            val bannerH = bannerHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
            val bannerW = (viewportWidthDp - 24f).coerceIn(120f, 360f)
            val bannerLeft = ((viewportWidthDp - bannerW) * 0.5f).coerceAtLeast(12f)
            val bannerBottom = (thumbDockTopY - HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(safeTopInset + bannerH)
            HudRect(
                left = bannerLeft,
                top = (bannerBottom - bannerH).coerceAtLeast(safeTopInset),
                right = (bannerLeft + bannerW).coerceAtMost(viewportWidthDp - 12f),
                bottom = bannerBottom,
            )
        } else {
            null
        }

        return WorldHudOneHandedLayoutGeometry(
            effectiveMode = effectiveMode,
            movementPadBounds = movementPadBounds,
            actionClusterBounds = actionClusterBounds,
            utilityRailBounds = utilityRailBounds,
            bannerBounds = bannerBounds,
            chatBarBounds = chatBarBounds,
            outerStackWidthDp = outerStackWidth,
            thumbDockTopY = thumbDockTopY,
            maxUtilityRailHeightDp = maxRailHeight,
        )
    }

    /** Input dimensions and optional custom normalized position for a 2D HUD cluster. */
    data class Hud2dClusterLayoutSpec(
        val clusterId: Hud2dClusterId,
        val widthDp: Float,
        val heightDp: Float,
        val customPosition: Hud2dClusterPosition? = null,
    )

    /** Resolved safe-area clamped bounding box for a 2D HUD cluster. */
    data class Hud2dResolvedClusterPlacement(
        val clusterId: Hud2dClusterId,
        val bounds: HudRect,
        val snappedPosition: Hud2dClusterPosition,
        val isCustom: Boolean,
    )

    /**
     * Computes the draggable safe-area rectangle (in dp) for 2D HUD clusters inside the viewport,
     * applying edge insets from [HudOverlayLayoutSettings].
     */
    fun compute2dSafeArea(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
        minEdgeMarginDp: Float = 8f,
        trailingDrawerClearanceDp: Float = 0f,
        imeBottomInsetDp: Float = 0f,
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val n = layoutSettings.normalized()
        val padH = (minEdgeMarginDp + n.overlayExtraHorizontalInsetDp.toFloat()).coerceAtMost(safeW * 0.4f)
        val padTop = (minEdgeMarginDp + n.overlayExtraTopInsetDp.toFloat()).coerceAtMost(safeH * 0.4f)
        val padBottom = (minEdgeMarginDp + n.overlayExtraBottomInsetDp.toFloat()).coerceAtMost(safeH * 0.4f)
        val sanitizedTrailingClearance = trailingDrawerClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val sanitizedImeBottom = imeBottomInsetDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        return HudRect(
            left = padH,
            top = padTop,
            right = (safeW - padH - sanitizedTrailingClearance).coerceAtLeast(padH + 1f),
            bottom = (safeH - padBottom - sanitizedImeBottom).coerceAtLeast(padTop + 1f),
        )
    }

    /**
     * Default normalized `[0f, 1f]` grid coordinates for each 2D HUD cluster, preserving
     * [ThumbstickPlacement] bottom-corner mirroring when no custom position is saved.
     */
    fun defaultClusterPosition(
        clusterId: Hud2dClusterId,
        thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    ): Hud2dClusterPosition {
        val slots = resolve(thumbstickPlacement)
        return when (clusterId) {
            Hud2dClusterId.TOP_ESSENTIALS -> Hud2dClusterPosition(0f, 0f)

            Hud2dClusterId.PERF_LAG -> Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)

            Hud2dClusterId.MINIMAP -> Hud2dClusterPosition(1f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)

            Hud2dClusterId.MOVEMENT_PAD -> if (slots.movementPadHorizontalAlignment == Alignment.End) {
                Hud2dClusterPosition(1f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
            } else {
                Hud2dClusterPosition(0f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
            }

            Hud2dClusterId.ACTION_CLUSTER -> if (slots.camFlyHorizontalAlignment == Alignment.Start) {
                Hud2dClusterPosition(0f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
            } else {
                Hud2dClusterPosition(1f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
            }

            Hud2dClusterId.CHAT_BAR -> Hud2dClusterPosition(0.5f, 1f)

            Hud2dClusterId.DESKTOP_CAMERA_HUD -> Hud2dClusterPosition(1f, 3f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)

            Hud2dClusterId.MACRO_STRIP -> Hud2dClusterPosition(0.5f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)

            Hud2dClusterId.VOICE_CAPTIONS -> Hud2dClusterPosition(0.5f, 4f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)

            Hud2dClusterId.HOP_ITINERARY -> Hud2dClusterPosition(0.5f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        }
    }

    /**
     * Computes the exact live default-mode viewport bounds for an uncustomized 2D HUD cluster,
     * matching the Compose alignments and clearance padding applied in `WorldHudTopOverlay` and
     * `WorldOverlaySheetHost`.
     */
    fun computeDefaultClusterBounds(
        clusterId: Hud2dClusterId,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
        topStartEndPaddingDp: Float = 0f,
        perfLagTopOffsetDp: Float = 8f,
        perfLagEndPaddingDp: Float = topStartEndPaddingDp,
        minimapTopClearanceDp: Float = HUD_MIN_TOP_BAR_HEIGHT.value,
        hudBottomClearanceDp: Float = HUD_MIN_BOTTOM_BAR_HEIGHT.value,
        extraHudPadHDp: Float = 0f,
        extraHudPadTopDp: Float = 0f,
        extraHudPadBottomDp: Float = 0f,
        trailingDrawerClearanceDp: Float = 0f,
        densityProfile: DensityProfile = DensityProfile.STANDARD,
        hudTopClearanceDp: Float = minimapTopClearanceDp,
        activeTopBanner: Boolean = false,
        measuredBannerHeightDp: Float = 0f,
        topBannerLayout: TopBannerSlotLayout? = null,
        voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout? = null,
    ): HudRect = computeHud2dDefaultClusterBounds(
        clusterId = clusterId,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        thumbstickPlacement = thumbstickPlacement,
        topStartEndPaddingDp = topStartEndPaddingDp,
        perfLagTopOffsetDp = perfLagTopOffsetDp,
        perfLagEndPaddingDp = perfLagEndPaddingDp,
        minimapTopClearanceDp = minimapTopClearanceDp,
        hudBottomClearanceDp = hudBottomClearanceDp,
        extraHudPadHDp = extraHudPadHDp,
        extraHudPadTopDp = extraHudPadTopDp,
        extraHudPadBottomDp = extraHudPadBottomDp,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        densityProfile = densityProfile,
        hudTopClearanceDp = hudTopClearanceDp,
        activeTopBanner = activeTopBanner,
        measuredBannerHeightDp = measuredBannerHeightDp,
        topBannerLayout = topBannerLayout,
        voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
    )

    /**
     * Computes the viewport bounds of an active Top-Center banner slot (`WorldTopCenterBannerSlot`),
     * using [HUD_MIN_TOP_BANNER_HEIGHT] as a minimum height floor before the first measurement.
     */
    fun computeTopBannerBounds(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        hudTopClearanceDp: Float,
        topBannerLayout: TopBannerSlotLayout,
        measuredBannerHeightDp: Float = 0f,
        edgeMarginDp: Float = 12f,
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val startMargin = maxOf(edgeMarginDp, topBannerLayout.startPaddingDp.value)
        val clearSpanEnd = (safeW - topBannerLayout.endPaddingDp.value).coerceAtLeast(startMargin)
        val clearSpanWidth = (clearSpanEnd - startMargin).coerceAtLeast(0f)
        val bannerWidth = topBannerLayout.maxWidthDp.value.coerceIn(0f, clearSpanWidth)
        val bannerLeft = startMargin + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
        val bannerTop = hudTopClearanceDp.takeIf { it.isFinite() }?.coerceIn(0f, safeH) ?: 0f
        val bannerHeight = measuredBannerHeightDp
            .takeIf { it.isFinite() }
            ?.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value)
            ?: HUD_MIN_TOP_BANNER_HEIGHT.value
        return HudRect(
            left = bannerLeft,
            top = bannerTop,
            right = (bannerLeft + bannerWidth).coerceAtMost(safeW),
            bottom = (bannerTop + bannerHeight).coerceAtMost(safeH),
        )
    }

    /**
     * Converts a cluster's top-left dp offset inside the viewport into normalized `[0f, 1f]`
     * safe-area coordinates, optionally snapping to the configured grid subdivisions.
     */
    fun normalizedPositionFromOffset(
        topLeftXDp: Float,
        topLeftYDp: Float,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        safeArea: HudRect,
        snapToGrid: Boolean = true,
        gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
        gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
    ): Hud2dClusterPosition {
        val effectiveW = clusterWidthDp.coerceIn(0f, safeArea.width)
        val effectiveH = clusterHeightDp.coerceIn(0f, safeArea.height)
        val travelX = (safeArea.width - effectiveW).coerceAtLeast(0f)
        val travelY = (safeArea.height - effectiveH).coerceAtLeast(0f)
        val normX = if (travelX > 0.5f && topLeftXDp.isFinite()) {
            ((topLeftXDp - safeArea.left) / travelX).coerceIn(0f, 1f)
        } else {
            0f
        }
        val normY = if (travelY > 0.5f && topLeftYDp.isFinite()) {
            ((topLeftYDp - safeArea.top) / travelY).coerceIn(0f, 1f)
        } else {
            0f
        }
        val clamped = Hud2dClusterPosition(normX, normY).clamped()
        return if (snapToGrid) clamped.snapped(gridColumns, gridRows) else clamped
    }

    /**
     * Projects a normalized `[0f, 1f]` position into clamped dp bounds strictly inside [safeArea],
     * clearing [protectedTopEndBounds] (Top-End Zen toggle / MCP Kill Switch) whenever possible.
     */
    fun resolveClusterBounds(
        position: Hud2dClusterPosition,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        safeArea: HudRect,
        protectedTopEndBounds: HudRect? = null,
        gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
    ): HudRect {
        val clampedPos = position.clamped()
        val effectiveW = clusterWidthDp.coerceIn(0f, safeArea.width)
        val effectiveH = clusterHeightDp.coerceIn(0f, safeArea.height)
        val maxLeft = (safeArea.right - effectiveW).coerceAtLeast(safeArea.left)
        val maxTop = (safeArea.bottom - effectiveH).coerceAtLeast(safeArea.top)
        var left = (safeArea.left + clampedPos.x * (maxLeft - safeArea.left)).coerceIn(safeArea.left, maxLeft)
        var top = (safeArea.top + clampedPos.y * (maxTop - safeArea.top)).coerceIn(safeArea.top, maxTop)
        var rect = HudRect(left = left, top = top, right = left + effectiveW, bottom = top + effectiveH)

        if (protectedTopEndBounds != null && rect.overlaps(protectedTopEndBounds)) {
            val shiftedLeft = protectedTopEndBounds.left - gutterDp - effectiveW
            val shiftedDown = protectedTopEndBounds.bottom + gutterDp
            if (shiftedLeft >= safeArea.left) {
                left = shiftedLeft.coerceIn(safeArea.left, maxLeft)
                rect = HudRect(left = left, top = top, right = left + effectiveW, bottom = top + effectiveH)
            } else if (shiftedDown <= maxTop) {
                top = shiftedDown.coerceIn(safeArea.top, maxTop)
                rect = HudRect(left = left, top = top, right = left + effectiveW, bottom = top + effectiveH)
            } else {
                // Tight viewport fallback: push as far below Top-End as fits inside safeArea.
                top = maxTop
                rect = HudRect(left = left, top = top, right = left + effectiveW, bottom = top + effectiveH)
            }
        }
        return rect
    }

    /**
     * Returns whether [activeTopBanner] should reserve a fixed obstacle rectangle in the 2D HUD
     * cluster solver. The temporary [TopCenterBannerKind.HUD_2D_LAYOUT_EDIT] banner floats above
     * the edit canvas without displacing clusters so positions remain identical after exiting edit
     * mode, while runtime banners (such as MCP approval or Safe Arrival) remain obstacles.
     */
    fun isTopBannerFixedObstacle(activeTopBanner: TopCenterBannerKind?): Boolean = activeTopBanner != null && activeTopBanner != TopCenterBannerKind.HUD_2D_LAYOUT_EDIT

    /**
     * Computes the fixed obstacle rectangle for [activeTopBanner] when it should displace 2D HUD
     * clusters, or `null` when no banner is active, one-handed mode is active, or the banner is
     * the non-displacing [TopCenterBannerKind.HUD_2D_LAYOUT_EDIT] overlay.
     */
    fun resolveTopBannerFixedObstacle(
        activeTopBanner: TopCenterBannerKind?,
        isOneHandedActive: Boolean,
        topBannerLayout: TopBannerSlotLayout?,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        hudTopClearanceDp: Float,
        measuredBannerHeightDp: Float = 0f,
        edgeMarginDp: Float = 12f,
    ): HudRect? {
        if (!isTopBannerFixedObstacle(activeTopBanner) || isOneHandedActive || topBannerLayout == null) {
            return null
        }
        return computeTopBannerBounds(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            hudTopClearanceDp = hudTopClearanceDp,
            topBannerLayout = topBannerLayout,
            measuredBannerHeightDp = measuredBannerHeightDp,
            edgeMarginDp = edgeMarginDp,
        )
    }

    /**
     * Immutable snapshot of the active 2D HUD layout inputs used by [resolveDragPreview] so
     * pointer-move drag preview evaluation avoids rebuilding obstacle lists on every frame.
     */
    data class Hud2dDragPreviewContext(
        val viewportWidthDp: Float,
        val viewportHeightDp: Float,
        val safeArea: HudRect,
        val clusters: List<Hud2dClusterLayoutSpec>,
        val resolvedSiblingBounds: Map<Hud2dClusterId, HudRect>,
        val layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
        val thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
        val protectedTopEndBounds: HudRect? = null,
        val gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
        val trailingDrawerClearanceDp: Float = 0f,
        val imeBottomInsetDp: Float = 0f,
        val fixedObstacles: List<HudRect> = emptyList(),
    )

    /**
     * Result of evaluating a dragged 2D HUD cluster's candidate position against active sibling
     * clusters, [protectedTopEndBounds], and [fixedObstacles] using the same rules as
     * [solve2dClusterLayout].
     */
    data class Hud2dDragPreviewResult(
        val placement: Hud2dResolvedClusterPlacement,
        val wasDeflected: Boolean,
        val rawBounds: HudRect,
    )

    /**
     * Structured outcome of a directional grid-ray nudge from [resolveDirectionalNudge].
     */
    data class Hud2dDirectionalNudgeResult(
        val moved: Boolean,
        val position: Hud2dClusterPosition,
        val hitBlockedBoundary: Boolean,
        val bounds: HudRect,
    )

    /**
     * Combined output of solving active 2D HUD cluster placements and snapshotting the matching
     * [Hud2dDragPreviewContext] for zero-allocation drag preview queries.
     */
    data class Hud2dActiveLayoutSolution(
        val placements: Map<Hud2dClusterId, Hud2dResolvedClusterPlacement>,
        val previewContext: Hud2dDragPreviewContext?,
    )

    /**
     * Pure JVM geometry solver for all 2D HUD clusters with custom or default normalized grid
     * coordinates. Guarantees zero off-screen clipping across portrait phone, landscape phone,
     * and tablet viewports, protects Top-End controls, and resolves pairwise overlaps cleanly.
     */
    fun solve2dClusterLayout(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        clusters: List<Hud2dClusterLayoutSpec>,
        layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
        thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
        protectedTopEndBounds: HudRect? = null,
        gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
        trailingDrawerClearanceDp: Float = 0f,
        imeBottomInsetDp: Float = 0f,
        fixedObstacles: List<HudRect> = emptyList(),
    ): Map<Hud2dClusterId, Hud2dResolvedClusterPlacement> = solveHud2dClusterLayout(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        clusters = clusters,
        layoutSettings = layoutSettings,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        gutterDp = gutterDp,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        fixedObstacles = fixedObstacles,
    )

    /**
     * Evaluates a dragged cluster's [candidatePosition] against active sibling clusters,
     * [Hud2dDragPreviewContext.protectedTopEndBounds], and [Hud2dDragPreviewContext.fixedObstacles]
     * using the same collision rules as [solve2dClusterLayout], ensuring that committing
     * [Hud2dDragPreviewResult.placement]`.snappedPosition` settles at the exact previewed bounds.
     */
    fun resolveDragPreview(
        clusterId: Hud2dClusterId,
        candidatePosition: Hud2dClusterPosition,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        context: Hud2dDragPreviewContext,
    ): Hud2dDragPreviewResult = resolveHud2dDragPreview(
        clusterId = clusterId,
        candidatePosition = candidatePosition,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        context = context,
    )

    /**
     * Convenience pure-JVM overload that builds a [Hud2dDragPreviewContext] from [clusters] and
     * [fixedObstacles] and resolves the dragged cluster's preview placement.
     */
    fun resolveDragPreview(
        clusterId: Hud2dClusterId,
        candidatePosition: Hud2dClusterPosition,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        clusters: List<Hud2dClusterLayoutSpec>,
        layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
        thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
        protectedTopEndBounds: HudRect? = null,
        gutterDp: Float = HUD_SLOT_VERTICAL_GUTTER.value,
        trailingDrawerClearanceDp: Float = 0f,
        imeBottomInsetDp: Float = 0f,
        fixedObstacles: List<HudRect> = emptyList(),
    ): Hud2dDragPreviewResult = resolveHud2dDragPreview(
        clusterId = clusterId,
        candidatePosition = candidatePosition,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        clusters = clusters,
        layoutSettings = layoutSettings,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        gutterDp = gutterDp,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        fixedObstacles = fixedObstacles,
    )

    /**
     * Resolves a TalkBack or D-pad directional grid nudge by scanning cells strictly ahead along
     * the requested axis on the 6x6 safe-area grid, verifying commit-to-recomposition parity, and
     * falling back to the forward half-plane when the entire forward ray on the starting axis is blocked.
     */
    fun resolveDirectionalNudge(
        clusterId: Hud2dClusterId,
        currentSnappedPosition: Hud2dClusterPosition,
        dxCells: Int,
        dyCells: Int,
        clusterWidthDp: Float,
        clusterHeightDp: Float,
        context: Hud2dDragPreviewContext,
    ): Hud2dDirectionalNudgeResult = resolveHud2dDirectionalNudge(
        clusterId = clusterId,
        currentSnappedPosition = currentSnappedPosition,
        dxCells = dxCells,
        dyCells = dyCells,
        clusterWidthDp = clusterWidthDp,
        clusterHeightDp = clusterHeightDp,
        context = context,
    )
}
