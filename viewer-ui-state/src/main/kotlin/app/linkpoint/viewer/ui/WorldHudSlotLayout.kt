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
        vehicleCockpitActive: Boolean = false,
        windowClass: LinkpointWindowClass = classifyLinkpointWindowClass(
            widthDp = viewportWidthDp,
            heightDp = viewportHeightDp,
            posture = posture,
            desktopFloatersEnabled = desktopFloatersEnabled,
        ),
    ): WorldHudOneHandedLayoutGeometry? {
        val normalizedLayout = layoutSettings.normalized()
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
        val rawPadWidth = if (vehicleCockpitActive) {
            val railPreservingWidth = (
                availableHorizontalSpan - HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH.value - HUD_SLOT_HORIZONTAL_GUTTER.value
                ).coerceAtLeast(HUD_VEHICLE_COCKPIT_COMPACT_MIN_WIDTH.value)
            minOf(HUD_VEHICLE_COCKPIT_MAX_WIDTH.value, railPreservingWidth)
        } else if (useDpad) {
            maxOf(dpadSpan, toolbarWidth)
        } else {
            maxOf(joystickDiameter, toolbarWidth)
        }
        val rawPadHeight = if (vehicleCockpitActive) {
            HUD_VEHICLE_COCKPIT_ESTIMATED_HEIGHT.value * normalizedLayout.movementPadScale.coerceAtLeast(1f)
        } else if (useDpad) {
            toolbarHeight + padToolbarSpacing + dpadSpan
        } else {
            toolbarHeight + padToolbarSpacing + joystickDiameter
        }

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
        sideToolbarStartClearanceDp: Float = 0f,
        sideToolbarEndClearanceDp: Float = 0f,
        isRtl: Boolean = false,
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val n = layoutSettings.normalized()
        val padH = (minEdgeMarginDp + n.overlayExtraHorizontalInsetDp.toFloat()).coerceAtMost(safeW * 0.4f)
        val padTop = (minEdgeMarginDp + n.overlayExtraTopInsetDp.toFloat()).coerceAtMost(safeH * 0.4f)
        val padBottom = (minEdgeMarginDp + n.overlayExtraBottomInsetDp.toFloat()).coerceAtMost(safeH * 0.4f)
        val sanitizedTrailingClearance = trailingDrawerClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val sanitizedImeBottom = imeBottomInsetDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val sanitizedStartRail = sideToolbarStartClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val sanitizedEndRail = sideToolbarEndClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val effectiveStartReserve = maxOf(padH, sanitizedStartRail).coerceAtMost(safeW * 0.48f)
        val effectiveTrailingReserve = maxOf(padH + sanitizedTrailingClearance, sanitizedEndRail)
        val (left, right) = if (isRtl) {
            val physicalRight = (safeW - effectiveStartReserve).coerceAtLeast(1f)
            val physicalLeft = effectiveTrailingReserve.coerceAtMost((physicalRight - 1f).coerceAtLeast(0f))
            physicalLeft to physicalRight
        } else {
            val physicalLeft = effectiveStartReserve
            val physicalRight = (safeW - effectiveTrailingReserve).coerceAtLeast(physicalLeft + 1f)
            physicalLeft to physicalRight
        }
        return HudRect(
            left = left,
            top = padTop,
            right = right,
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
        sideToolbarStartClearanceDp: Float = 0f,
        sideToolbarEndClearanceDp: Float = 0f,
        isRtl: Boolean = false,
        vehicleCockpitActive: Boolean = false,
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
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
        vehicleCockpitActive = vehicleCockpitActive,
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
        isRtl: Boolean = false,
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val startMargin = maxOf(edgeMarginDp, topBannerLayout.startPaddingDp.value)
        val endMargin = topBannerLayout.endPaddingDp.value
        val leftMargin = if (isRtl) endMargin else startMargin
        val rightMargin = if (isRtl) startMargin else endMargin
        val clearSpanEnd = (safeW - rightMargin).coerceAtLeast(leftMargin)
        val clearSpanWidth = (clearSpanEnd - leftMargin).coerceAtLeast(0f)
        val bannerWidth = topBannerLayout.maxWidthDp.value.coerceIn(0f, clearSpanWidth)
        val bannerLeft = leftMargin + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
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
            val shiftedRight = protectedTopEndBounds.right + gutterDp
            val shiftedDown = protectedTopEndBounds.bottom + gutterDp
            val protectedCenterX = (protectedTopEndBounds.left + protectedTopEndBounds.right) * 0.5f
            val safeAreaCenterX = (safeArea.left + safeArea.right) * 0.5f
            val prefersShiftRight = protectedCenterX < safeAreaCenterX
            if (prefersShiftRight && shiftedRight <= maxLeft) {
                left = shiftedRight.coerceIn(safeArea.left, maxLeft)
                rect = HudRect(left = left, top = top, right = left + effectiveW, bottom = top + effectiveH)
            } else if (!prefersShiftRight && shiftedLeft >= safeArea.left) {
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
        isRtl: Boolean = false,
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
            isRtl = isRtl,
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
        val sideToolbarStartClearanceDp: Float = 0f,
        val sideToolbarEndClearanceDp: Float = 0f,
        val isRtl: Boolean = false,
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
        sideToolbarStartClearanceDp: Float = 0f,
        sideToolbarEndClearanceDp: Float = 0f,
        isRtl: Boolean = false,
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
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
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
        sideToolbarStartClearanceDp: Float = 0f,
        sideToolbarEndClearanceDp: Float = 0f,
        isRtl: Boolean = false,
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
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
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
