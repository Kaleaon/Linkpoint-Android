package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens

/** Combined minimap clearance, budget, and top-center banner layout computed by [WorldHudCoordinator]. */
data class WorldMinimapAndBannerClearance(
    val minimapTopClearance: Dp,
    val bottomReservedForMinimap: Dp,
    val minimapBudget: WorldMinimapBudget,
    val topBannerLayout: TopBannerSlotLayout,
)

/**
 * Computes minimap top/bottom clearances, 2D minimap size budget, and top-center priority banner
 * clear-span layout in one pure-Kotlin pass so [WorldScreen] does not duplicate clearance math.
 */
fun computeMinimapAndBannerClearance(
    viewportWidthDp: Dp,
    viewportMaxHeightDp: Dp,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    measuredBannerHeight: Dp,
    isCompactPhone: Boolean,
    bannerActive: Boolean,
    camFlyOnTrailingEdge: Boolean,
    measuredActionClusterHeight: Dp,
    measuredMovementPadHeight: Dp,
    isNarrowActionStack: Boolean,
    useDpad: Boolean,
    autoHideWhenIdle: Boolean,
    movementPadRevealed: Boolean,
    joystickDiameterDp: Dp,
    zenMode: Boolean,
    imeVisible: Boolean,
    minimapScale: Float,
    extraHorizontalInsetDp: Dp,
    minimapVisible: Boolean,
    minimapPanned: Boolean,
    anyBottomSheetExpanded: Boolean,
    trailingDrawerClearance: Dp,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    desktopCameraHudVisible: Boolean = false,
    measuredDesktopCameraHudHeight: Dp = 0.dp,
    extraBottomInsetDp: Dp = 0.dp,
    bottomEndClusterAtBottomEnd: Boolean = true,
    hasDesktopTaskbar: Boolean = false,
    measuredUtilityRailHeight: Dp = 0.dp,
    oneHandedUtilityRailVisible: Boolean = shouldShowOneHandedUtilityRail(
        isOneHandedActive = effectiveOneHandedMode.isActive,
        imeVisible = imeVisible,
    ),
    topSafePaneWidthDp: Dp = Dp.Unspecified,
    hopItineraryInDefaultSlot: Boolean = false,
    measuredHopItineraryHeight: Dp = 0.dp,
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    leadingOcclusionWidthDp: Dp = 0.dp,
    topStripHeightDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    movementPadScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    actionClusterScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    isSeated: Boolean = false,
    isGroundSitting: Boolean = false,
    isFlying: Boolean = false,
    hasWornHud: Boolean = false,
    hudAdjustActive: Boolean = false,
    postureExpanded: Boolean = false,
    isTabletViewport: Boolean = false,
): WorldMinimapAndBannerClearance {
    val minimapTopClearance = computeMinimapTopClearance(
        hudTopClearance = hudTopClearance,
        measuredBannerHeight = if (bannerActive) measuredBannerHeight else 0.dp,
        isCompactPhone = isCompactPhone,
        bannerActive = bannerActive,
        hopItineraryActive = hopItineraryInDefaultSlot,
        measuredHopItineraryHeight = if (hopItineraryInDefaultSlot) measuredHopItineraryHeight else 0.dp,
    )
    val measuredRightBottomClusterHeight = if (camFlyOnTrailingEdge) {
        measuredActionClusterHeight
    } else {
        measuredMovementPadHeight
    }
    val (_, fallbackMovementPadHeight) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = useDpad,
        autoHideWhenIdle = autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameterDp,
        isTabletViewport = isTabletViewport,
        movementPadScale = movementPadScale,
    )
    val fallbackActionClusterHeight = computeActionClusterFallbackHeightDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudAdjustActive,
        postureExpanded = postureExpanded,
        actionClusterScale = actionClusterScale,
    )
    val fallbackRightBottomHeight = if (camFlyOnTrailingEdge) {
        fallbackActionClusterHeight
    } else {
        fallbackMovementPadHeight
    }
    val trailingClusterHeight = if (effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB) {
        maxOf(measuredMovementPadHeight, fallbackMovementPadHeight) +
            maxOf(measuredActionClusterHeight, fallbackActionClusterHeight) +
            HUD_SLOT_VERTICAL_GUTTER
    } else {
        maxOf(measuredRightBottomClusterHeight, fallbackRightBottomHeight)
    }
    val desktopCameraHudActive = !zenMode &&
        !imeVisible &&
        desktopCameraHudVisible &&
        isDesktopHudViewport(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportMaxHeightDp,
        )
    val baseBottomReserved = if (
        !zenMode &&
        !imeVisible &&
        (bottomEndClusterAtBottomEnd || effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB)
    ) {
        hudBottomClearance + trailingClusterHeight + HUD_SLOT_VERTICAL_GUTTER
    } else {
        hudBottomClearance + HUD_SLOT_VERTICAL_GUTTER
    }
    val utilityRailBottomReserved = if (
        effectiveOneHandedMode.isActive &&
        oneHandedUtilityRailVisible &&
        measuredUtilityRailHeight > 0.dp
    ) {
        hudBottomClearance + measuredUtilityRailHeight + HUD_SLOT_VERTICAL_GUTTER
    } else {
        0.dp
    }
    val effectiveBaseBottomReserved = maxOf(baseBottomReserved, utilityRailBottomReserved)
    val bottomReservedForMinimap = if (desktopCameraHudActive) {
        val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
            desktopCameraHudScale = desktopCameraHudScale,
        )
        val aboveTaskbarBottom = if (hasDesktopTaskbar) {
            6.dp + extraBottomInsetDp
        } else {
            6.dp + extraBottomInsetDp + desktopCameraHudFallback.taskbarToggleHeightDp + HUD_SLOT_VERTICAL_GUTTER
        }
        val panelBaseBottom = if (bottomEndClusterAtBottomEnd) {
            maxOf(effectiveBaseBottomReserved, aboveTaskbarBottom)
        } else {
            aboveTaskbarBottom
        }
        val effectiveCameraHudHeight = maxOf(
            measuredDesktopCameraHudHeight,
            desktopCameraHudFallback.panelHeightDp,
        )
        panelBaseBottom + effectiveCameraHudHeight + HUD_SLOT_VERTICAL_GUTTER
    } else {
        effectiveBaseBottomReserved
    }
    val minimapBudget = computeMinimapBudget(
        viewportWidthDp = viewportWidthDp,
        availableHeightDp = (viewportMaxHeightDp - minimapTopClearance - bottomReservedForMinimap).coerceAtLeast(0.dp),
        scale = minimapScale,
        extraHorizontalInsetDp = extraHorizontalInsetDp,
        isPanned = minimapPanned,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
        topStripHeightDp = topStripHeightDp,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
    )
    val minimapEndPaddingForBanner = maxOf(
        densityTokens.listSpacing + extraHorizontalInsetDp.coerceAtLeast(0.dp),
        sideToolbarEndClearanceDp.coerceAtLeast(0.dp),
    )
    val topBannerLayout = computeTopBannerSlotLayout(
        viewportWidthDp = viewportWidthDp,
        minimapVisible = !zenMode && minimapVisible && !anyBottomSheetExpanded,
        minimapWidthDp = minimapBudget.widthDp,
        minimapEndPadding = minimapEndPaddingForBanner,
        trailingOcclusionWidthDp = maxOf(trailingDrawerClearance, sideToolbarEndClearanceDp),
        safePaneWidthDp = topSafePaneWidthDp,
        leadingOcclusionWidthDp = maxOf(leadingOcclusionWidthDp, sideToolbarStartClearanceDp),
    )
    return WorldMinimapAndBannerClearance(
        minimapTopClearance = minimapTopClearance,
        bottomReservedForMinimap = bottomReservedForMinimap,
        minimapBudget = minimapBudget,
        topBannerLayout = topBannerLayout,
    )
}

/**
 * Returns `true` when `world_one_handed_utility_rail` should be rendered.
 * Hides the utility rail while the soft keyboard (IME) is visible so it never collapses
 * `outerStackWidthDp` to `0.dp` and jumps into the bottom corner above the chat bar.
 */
fun shouldShowOneHandedUtilityRail(
    isOneHandedActive: Boolean,
    imeVisible: Boolean,
): Boolean = isOneHandedActive && !imeVisible

/**
 * Shared render/layout specification for `world_one_handed_utility_rail` so
 * [WorldHudTopOverlay] and [WorldHudSlotLayout.solveOneHandedSlots] always model and render
 * the exact same vertical item count.
 */
data class OneHandedUtilityRailSpec(
    val showCoreEssentials: Boolean,
    val showReleaseKeys: Boolean,
    val showMcpKillSwitch: Boolean,
    val showZenControls: Boolean,
    val showRestoreControls: Boolean,
    val showZenToggle: Boolean = true,
    val showSwapButton: Boolean = true,
) {
    val itemCount: Int
        get() = (if (showCoreEssentials) 3 else 0) + // Voice, Quick, Tools
            (if (showReleaseKeys) 1 else 0) +
            (if (showMcpKillSwitch) 1 else 0) +
            (if (showZenControls) 2 else 0) + // MasterAudioMuteButton, NotificationBellButton
            (if (showRestoreControls) 2 else 0) + // QuickPrefsRestore + RestoreHud
            (if (showZenToggle) 1 else 0) +
            (if (showSwapButton) 1 else 0)
}

/**
 * Resolves the exact sections rendered inside `world_one_handed_utility_rail`.
 * Default non-Zen state renders 5 core icon actions: Voice, Quick, Tools, Zen, and Swap.
 */
fun resolveOneHandedUtilityRailSpec(
    zenMode: Boolean,
    showTopEssentialsBar: Boolean = true,
    mcpKillSwitchVisible: Boolean = false,
    releaseKeysVisible: Boolean = false,
): OneHandedUtilityRailSpec = OneHandedUtilityRailSpec(
    showCoreEssentials = !zenMode && showTopEssentialsBar,
    showReleaseKeys = !zenMode && showTopEssentialsBar && releaseKeysVisible,
    showMcpKillSwitch = mcpKillSwitchVisible,
    showZenControls = zenMode,
    showRestoreControls = !zenMode && !showTopEssentialsBar,
)

/**
 * Computes the exact vertical control count rendered inside `world_one_handed_utility_rail`.
 */
fun computeOneHandedUtilityRailItemCount(
    zenMode: Boolean,
    showTopEssentialsBar: Boolean = true,
    mcpKillSwitchVisible: Boolean = false,
    releaseKeysVisible: Boolean = false,
): Int = resolveOneHandedUtilityRailSpec(
    zenMode = zenMode,
    showTopEssentialsBar = showTopEssentialsBar,
    mcpKillSwitchVisible = mcpKillSwitchVisible,
    releaseKeysVisible = releaseKeysVisible,
).itemCount

/**
 * Returns `true` when any tool demoted from the one-handed utility rail into [WorldToolsMenuSheet]
 * (or conditional diagnostic/utility control) is currently active, so the one-handed Tools button
 * can display an active indicator badge.
 */
fun hasActiveOneHandedDemotedTool(
    activeTool: ActiveWorldTool,
    complexityXRayEnabled: Boolean,
    scriptDebugHasEntries: Boolean,
    scriptDebugUnreadCount: Int,
    audioMasterMuted: Boolean = false,
    liveFaceActive: Boolean = false,
    hasActiveBeacon: Boolean = false,
    hasDiagnosticOverlays: Boolean = false,
    objectBudgetXRayEnabled: Boolean = false,
): Boolean = activeTool == ActiveWorldTool.COMMAND_PALETTE ||
    activeTool == ActiveWorldTool.TARGET_PICKER ||
    activeTool == ActiveWorldTool.SCRIPT_DEBUG ||
    activeTool == ActiveWorldTool.PARCEL_BUDGET ||
    complexityXRayEnabled ||
    objectBudgetXRayEnabled ||
    scriptDebugHasEntries ||
    scriptDebugUnreadCount > 0 ||
    audioMasterMuted ||
    liveFaceActive ||
    hasActiveBeacon ||
    hasDiagnosticOverlays

/**
 * Computes the bottom padding for bottom-anchored priority banners in one-handed HUD mode,
 * clearing both the stacked thumb dock and the utility rail while clamping against the
 * available viewport height so banners cannot overlap top overlays or clip off-screen at 1.40x.
 */
fun computeOneHandedThumbDockBannerBottomPadding(
    maxHeightDp: Dp,
    hudTopClearance: Dp,
    hudBottomClearance: Dp,
    measuredMovementPadHeight: Dp,
    measuredActionClusterHeight: Dp,
    measuredUtilityRailHeight: Dp,
    zenMode: Boolean,
    imeVisible: Boolean,
    oneHandedLayout: WorldHudOneHandedLayoutGeometry? = null,
    measuredBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): Dp {
    val oneHandedOuterStackHeightDp = if (!zenMode && !imeVisible) {
        when {
            measuredMovementPadHeight > 0.dp && measuredActionClusterHeight > 0.dp ->
                measuredMovementPadHeight + measuredActionClusterHeight + HUD_SLOT_VERTICAL_GUTTER

            else -> measuredMovementPadHeight + measuredActionClusterHeight
        }
    } else {
        0.dp
    }
    val effectiveUtilityRailHeightDp = if (!imeVisible) {
        measuredUtilityRailHeight
    } else {
        0.dp
    }
    val dockClearance = maxOf(oneHandedOuterStackHeightDp, effectiveUtilityRailHeightDp)
    val measuredPadding = if (dockClearance > 0.dp) {
        hudBottomClearance + dockClearance + HUD_SLOT_VERTICAL_GUTTER
    } else {
        hudBottomClearance
    }
    val solvedPadding = if (!imeVisible && oneHandedLayout != null) {
        (maxHeightDp - oneHandedLayout.thumbDockTopY.dp + HUD_SLOT_VERTICAL_GUTTER)
            .coerceAtLeast(hudBottomClearance)
    } else {
        hudBottomClearance
    }
    val unclampedPadding = maxOf(measuredPadding, solvedPadding)
    val effectiveBannerHeight = measuredBannerHeight.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT)
    val maxThumbDockBottomPadding = (
        maxHeightDp - hudTopClearance - effectiveBannerHeight - HUD_SLOT_VERTICAL_GUTTER
        ).coerceAtLeast(hudBottomClearance)
    return unclampedPadding.coerceAtMost(maxThumbDockBottomPadding)
}

/**
 * Returns `true` when a bottom-row HUD cluster (Movement Pad or Action Cluster) has no custom
 * position override or its custom 2D grid position remains in the bottom row (`row >= gridRows - 1`,
 * matching the default `5f / DEFAULT_GRID_ROWS` bottom thumb-zone row and `1f` bottom edge).
 */
fun isBottomClusterInBottomRow(
    customPosition: Hud2dClusterPosition?,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
): Boolean {
    if (customPosition == null) return true
    val safeRows = gridRows.coerceAtLeast(1)
    val (_, row) = customPosition.cellIndices(rows = safeRows)
    return row >= safeRows - 1
}

/**
 * Returns `true` when the default bottom-end HUD cluster (`ACTION_CLUSTER` in left-handed mode or
 * `MOVEMENT_PAD` in right-handed mode) still occupies the bottom-end 2D grid corner.
 */
fun isBottomClusterInBottomEndCorner(
    customPosition: Hud2dClusterPosition?,
    gridColumns: Int = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS,
    gridRows: Int = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS,
): Boolean {
    if (customPosition == null) return true
    if (!isBottomClusterInBottomRow(customPosition = customPosition, gridRows = gridRows)) return false
    val safeCols = gridColumns.coerceAtLeast(1)
    val safeRows = gridRows.coerceAtLeast(1)
    val (col, _) = customPosition.cellIndices(columns = safeCols, rows = safeRows)
    return col >= safeCols - 1
}

/**
 * Computes the bottom padding for the bottom-center band (seated Stand button / quick-touch toast)
 * so on compact phones — or any viewport where the centered [centerBandWidth] button lacks a
 * [horizontalGutter] (8dp) margin from the opposing bottom clusters — it sits in a dedicated band
 * above the visible bottom-row clusters with an 8dp vertical gutter instead of colliding with them.
 *
 * When [isOneHandedActive] is `true`, accounts for both the vertically stacked thumb dock
 * (`movementPad + actionCluster + gutter`) and [measuredUtilityRailHeight].
 *
 * When [bottomClustersVisible] is `false` or no bottom dock/rail is visible, collapses directly
 * to [hudBottomClearance].
 */
fun computeBottomCenterBandBottomPadding(
    hudBottomClearance: Dp,
    measuredMovementPadHeight: Dp,
    measuredActionClusterHeight: Dp,
    isCompactPhone: Boolean,
    bottomClustersVisible: Boolean,
    minClusterHeight: Dp = 0.dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
    viewportWidthDp: Dp = Dp.Unspecified,
    measuredMovementPadWidth: Dp = 0.dp,
    measuredActionClusterWidth: Dp = 0.dp,
    clusterEdgePadding: Dp = HUD_BOTTOM_CLUSTER_EDGE_PADDING,
    centerBandWidth: Dp = HUD_STAND_BUTTON_WIDTH,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    trailingOcclusionWidthDp: Dp = 0.dp,
    movementPadVisible: Boolean = true,
    actionClusterVisible: Boolean = true,
    isOneHandedActive: Boolean = false,
    measuredUtilityRailHeight: Dp = 0.dp,
): Dp {
    val hasVisibleBottomDock = movementPadVisible ||
        actionClusterVisible ||
        (isOneHandedActive && measuredUtilityRailHeight > 0.dp)
    if (!bottomClustersVisible || !hasVisibleBottomDock) {
        return hudBottomClearance
    }
    val effectiveMovementPadHeight = if (movementPadVisible) measuredMovementPadHeight else 0.dp
    val effectiveActionClusterHeight = if (actionClusterVisible) measuredActionClusterHeight else 0.dp
    val effectiveMovementPadWidth = if (movementPadVisible) measuredMovementPadWidth else 0.dp
    val effectiveActionClusterWidth = if (actionClusterVisible) measuredActionClusterWidth else 0.dp
    val lacksHorizontalClearance = if (viewportWidthDp != Dp.Unspecified) {
        val effectiveViewportWidth = (viewportWidthDp - trailingOcclusionWidthDp).coerceAtLeast(0.dp)
        val maxClusterExtent = clusterEdgePadding + maxOf(effectiveMovementPadWidth, effectiveActionClusterWidth)
        val availableHalfSpan = effectiveViewportWidth * 0.5f - maxClusterExtent - horizontalGutter
        availableHalfSpan < centerBandWidth * 0.5f
    } else {
        false
    }
    return if (isCompactPhone || lacksHorizontalClearance) {
        val clusterHeight = if (isOneHandedActive) {
            val oneHandedStackHeight = when {
                movementPadVisible && actionClusterVisible ->
                    effectiveMovementPadHeight + effectiveActionClusterHeight + gutter

                movementPadVisible -> effectiveMovementPadHeight

                actionClusterVisible -> effectiveActionClusterHeight

                else -> 0.dp
            }
            maxOf(oneHandedStackHeight, measuredUtilityRailHeight, minClusterHeight)
        } else {
            maxOf(effectiveMovementPadHeight, effectiveActionClusterHeight, minClusterHeight)
        }
        hudBottomClearance + clusterHeight + gutter
    } else {
        hudBottomClearance
    }
}

/**
 * Resolves the bottom padding for [WorldDockedOverlayBand]'s bottom-center band (seated Stand
 * button / quick-touch banner) in one pure-Kotlin pass so [WorldScreen] does not duplicate
 * bottom-cluster visibility, placement, fallback sizing, and clearance math.
 */
fun resolveDockedBottomCenterBandBottomPadding(
    showMovementPad: Boolean,
    showActionCluster: Boolean,
    hudOverlayLayout: HudOverlayLayoutSettings,
    isNarrowActionStack: Boolean,
    useDpad: Boolean,
    autoHideWhenIdle: Boolean,
    movementPadRevealed: Boolean,
    joystickDiameter: Dp,
    viewportWidthDp: Dp,
    viewportHeightDp: Dp = Dp.Unspecified,
    isCompactPhone: Boolean,
    imeVisible: Boolean,
    isSeated: Boolean,
    isGroundSitting: Boolean,
    isFlying: Boolean,
    hasWornHud: Boolean,
    hudAdjustActive: Boolean,
    actionChipMinHeight: Dp,
    hudBottomClearance: Dp,
    measuredMovementPadWidth: Dp,
    measuredMovementPadHeight: Dp,
    measuredActionClusterWidth: Dp,
    measuredActionClusterHeight: Dp,
    extraHudPadH: Dp,
    trailingDrawerClearance: Dp,
    centerBandWidth: Dp = HUD_STAND_BUTTON_WIDTH,
    isOneHandedActive: Boolean = false,
    measuredUtilityRailHeight: Dp = 0.dp,
    isTabletViewport: Boolean = false,
): Dp {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
    )
    val activeClusterPositions = hudOverlayLayout.clusterPositionsFor(activeOrientation)
    val movementPadAtBottom = showMovementPad &&
        (isOneHandedActive || isBottomClusterInBottomRow(activeClusterPositions[Hud2dClusterId.MOVEMENT_PAD]))
    val actionClusterAtBottom = showActionCluster &&
        (isOneHandedActive || isBottomClusterInBottomRow(activeClusterPositions[Hud2dClusterId.ACTION_CLUSTER]))
    val (fallbackMovementPadWidth, fallbackMovementPadHeight) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = useDpad,
        autoHideWhenIdle = autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        isTabletViewport = isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val fallbackActionClusterWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudAdjustActive,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val estimatedMinClusterHeight = if (isOneHandedActive) {
        val effectivePadHeight = if (movementPadAtBottom) {
            maxOf(measuredMovementPadHeight, fallbackMovementPadHeight)
        } else {
            0.dp
        }
        val effectiveActionHeight = if (actionClusterAtBottom) {
            maxOf(measuredActionClusterHeight, actionChipMinHeight)
        } else {
            0.dp
        }
        when {
            movementPadAtBottom && actionClusterAtBottom ->
                effectivePadHeight + effectiveActionHeight + HUD_SLOT_VERTICAL_GUTTER

            movementPadAtBottom -> effectivePadHeight

            actionClusterAtBottom -> effectiveActionHeight

            else -> 0.dp
        }
    } else {
        when {
            movementPadAtBottom && autoHideWhenIdle && !movementPadRevealed -> {
                if (actionClusterAtBottom) 102.dp else fallbackMovementPadHeight
            }

            movementPadAtBottom -> fallbackMovementPadHeight

            actionClusterAtBottom -> actionChipMinHeight

            else -> 0.dp
        }
    }
    val effectiveUtilityRailHeight = if (isOneHandedActive && !imeVisible) {
        measuredUtilityRailHeight
    } else {
        0.dp
    }
    return computeBottomCenterBandBottomPadding(
        hudBottomClearance = hudBottomClearance,
        measuredMovementPadHeight = measuredMovementPadHeight,
        measuredActionClusterHeight = measuredActionClusterHeight,
        isCompactPhone = isCompactPhone,
        bottomClustersVisible = !imeVisible &&
            (movementPadAtBottom || actionClusterAtBottom || effectiveUtilityRailHeight > 0.dp),
        minClusterHeight = estimatedMinClusterHeight,
        viewportWidthDp = viewportWidthDp,
        measuredMovementPadWidth = if (measuredMovementPadWidth != Dp.Unspecified) {
            measuredMovementPadWidth
        } else {
            fallbackMovementPadWidth
        },
        measuredActionClusterWidth = if (measuredActionClusterWidth != Dp.Unspecified) {
            measuredActionClusterWidth
        } else {
            fallbackActionClusterWidth
        },
        clusterEdgePadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH,
        centerBandWidth = centerBandWidth,
        trailingOcclusionWidthDp = trailingDrawerClearance,
        movementPadVisible = movementPadAtBottom,
        actionClusterVisible = actionClusterAtBottom,
        isOneHandedActive = isOneHandedActive,
        measuredUtilityRailHeight = effectiveUtilityRailHeight,
    )
}

/**
 * Scale-aware unmeasured fallback dimensions for [HudMacroStripOverlay], matching its clamped
 * `380.dp * scale` max width, `(48.dp * scale).coerceAtLeast(48.dp)` touch-target button height,
 * and `4.dp * scale` top+bottom row padding (`8.dp * scale`).
 */
data class HudMacroStripFallbackDimensions(
    val widthDp: Dp,
    val heightDp: Dp,
)

/**
 * Resolves the scale-aware unmeasured fallback dimensions for [HudMacroStripOverlay].
 */
fun resolveHudMacroStripFallbackDimensions(
    macroStripScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): HudMacroStripFallbackDimensions {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(macroStripScale)
    val buttonHeight = (HUD_MIN_TOUCH_TARGET * clampedScale).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val verticalPadding = HUD_MACRO_STRIP_VERTICAL_ROW_PADDING * clampedScale
    return HudMacroStripFallbackDimensions(
        widthDp = HUD_MACRO_STRIP_MAX_WIDTH * clampedScale,
        heightDp = buttonHeight + verticalPadding,
    )
}

/**
 * Resolves the bottom padding (in dp) for [HudMacroStripOverlay] in its default bottom-center
 * slot. When [isSeated] is true, adds [seatedExtraClearance] above [bottomCenterBandBottomPadding]
 * so the macro strip stacks cleanly above `world_stand_up_button`.
 */
fun resolveHudMacroStripBottomPadding(
    bottomCenterBandBottomPadding: Dp,
    isSeated: Boolean,
    seatedExtraClearance: Dp = HUD_SEATED_STAND_BUTTON_CLEARANCE,
): Dp {
    val safeBase = bottomCenterBandBottomPadding.coerceAtLeast(0.dp)
    return if (isSeated) {
        safeBase + seatedExtraClearance.coerceAtLeast(0.dp)
    } else {
        safeBase
    }
}

/**
 * Returns true when [viewportHeightDp] has enough remaining vertical clearance between
 * [topClearanceDp] and [macroStripBottomPaddingDp] to fit [macroStripHeightDp] without
 * colliding with top chrome.
 */
fun hasHudMacroStripVerticalClearance(
    viewportHeightDp: Dp,
    topClearanceDp: Dp,
    macroStripBottomPaddingDp: Dp,
    macroStripHeightDp: Dp,
): Boolean {
    val availableHeight = (viewportHeightDp - topClearanceDp - macroStripBottomPaddingDp).coerceAtLeast(0.dp)
    return availableHeight >= macroStripHeightDp.coerceAtLeast(0.dp)
}

/**
 * Pure live-content visibility predicate for [HudMacroStripOverlay], aligning its suppression
 * guards with bottom HUD controls (`!imeVisible`, `!effectiveOneHandedMode.isActive`) and
 * transient bottom-center banners/bars (`!hasQuickTouchBanner`, `!buildFaceDropperActive`).
 *
 * Edit-mode placeholder mounting is handled separately by [shouldShowHudMacroStripPlaceholder] so
 * toggling [hudMacroStripVisible] off or having no saved macros still mounts the `MACRO_STRIP`
 * placeholder during `hud2dEditLayoutMode`.
 */
@Suppress("UNUSED_PARAMETER")
fun shouldShowHudMacroStrip(
    zenMode: Boolean,
    anyOverlayOpen: Boolean,
    hudLoupeActive: Boolean,
    hudMacroStripVisible: Boolean,
    hasMacros: Boolean,
    recordModeEnabled: Boolean,
    imeVisible: Boolean,
    hud2dEditLayoutMode: Boolean = false,
    effectiveOneHandedMode: OneHandedHudMode,
    showArPassthroughHud: Boolean = false,
    hasSelectedPick: Boolean = false,
    dockedBottomSheetActive: Boolean = false,
    hasQuickTouchBanner: Boolean = false,
    buildFaceDropperActive: Boolean = false,
    hasVerticalClearance: Boolean = true,
): Boolean = !zenMode &&
    !showArPassthroughHud &&
    !anyOverlayOpen &&
    !hudLoupeActive &&
    !imeVisible &&
    !effectiveOneHandedMode.isActive &&
    !hasSelectedPick &&
    !dockedBottomSheetActive &&
    !hasQuickTouchBanner &&
    !buildFaceDropperActive &&
    hasVerticalClearance &&
    hudMacroStripVisible &&
    (hasMacros || recordModeEnabled)

/**
 * Pure predicate for mounting [Hud2dClusterPlaceholder] for `MACRO_STRIP` during 2D HUD layout
 * editing when live [HudMacroStripOverlay] content is hidden.
 */
fun shouldShowHudMacroStripPlaceholder(
    zenMode: Boolean,
    imeVisible: Boolean,
    hud2dEditLayoutMode: Boolean,
    effectiveOneHandedMode: OneHandedHudMode,
    activeToolPresentationMode: WorldToolPresentationMode = WorldToolPresentationMode.NONE,
): Boolean = hud2dEditLayoutMode &&
    !zenMode &&
    !imeVisible &&
    !effectiveOneHandedMode.isActive &&
    activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT

/**
 * Computes the viewport-space dp bounding box of [HudMacroStripOverlay] when docked at the bottom
 * of [WorldDockedOverlayBand], using measured dimensions when available and falling back to
 * [resolveHudMacroStripFallbackDimensions] for [macroStripScale].
 */
fun computeHudMacroStripBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    bottomPaddingDp: Dp,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
    measuredWidthDp: Dp = Dp.Unspecified,
    measuredHeightDp: Dp = Dp.Unspecified,
    macroStripScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): HudRect {
    val safeW = viewportWidthDp.coerceAtLeast(0.dp)
    val safeH = viewportHeightDp.coerceAtLeast(0.dp)
    val startPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH.coerceAtLeast(0.dp)
    val endPadding = maxOf(startPadding, trailingDrawerClearance.coerceAtLeast(0.dp))
    val availableWidth = (safeW - startPadding - endPadding).coerceAtLeast(0.dp)
    val fallback = resolveHudMacroStripFallbackDimensions(macroStripScale = macroStripScale)
    val rawWidth = if (measuredWidthDp != Dp.Unspecified && measuredWidthDp > 0.dp) {
        measuredWidthDp
    } else {
        fallback.widthDp
    }
    val effectiveWidth = minOf(rawWidth, availableWidth)
    val effectiveHeight = if (measuredHeightDp != Dp.Unspecified && measuredHeightDp > 0.dp) {
        measuredHeightDp
    } else {
        fallback.heightDp
    }
    val left = startPadding + (availableWidth - effectiveWidth) * 0.5f
    val right = left + effectiveWidth
    val bottom = (safeH - bottomPaddingDp.coerceAtLeast(0.dp)).coerceIn(0.dp, safeH)
    val top = (bottom - effectiveHeight).coerceAtLeast(0.dp)
    return HudRect(
        left = left.value,
        top = top.value,
        right = right.value,
        bottom = bottom.value,
    )
}

/**
 * Immutable coordination model for mutually exclusive transient 3D HUD overlays on [WorldScreen].
 *
 * Rules:
 * - Expanding camera controls closes any open [ActiveWorldTool] drawer or object pick sheet.
 * - Opening any [ActiveWorldTool] drawer or object pick sheet collapses camera controls and
 *   the hover height popover.
 * - [camControlsExpanded] participates in [anyTransientOverlayOpen] and deterministic system
 *   Back dismissal right after [showHoverPopover] and [hudMenuOpen].
 */
data class WorldHudOverlayState(
    val activeTool: ActiveWorldTool = ActiveWorldTool.NONE,
    val hasSelectedPick: Boolean = false,
    val camControlsExpanded: Boolean = false,
    val showHoverPopover: Boolean = false,
    val hudMenuOpen: Boolean = false,
    val hudEditLayoutMode: Boolean = false,
    val hud2dEditLayoutMode: Boolean = false,
    val diagnosticPickMode: Boolean = false,
    val chatMiniFeedExpanded: Boolean = false,
) {
    val anyTransientOverlayOpen: Boolean
        get() = hasSelectedPick ||
            activeTool != ActiveWorldTool.NONE ||
            camControlsExpanded ||
            hudMenuOpen ||
            hudEditLayoutMode ||
            hud2dEditLayoutMode ||
            showHoverPopover ||
            diagnosticPickMode ||
            chatMiniFeedExpanded

    fun openTool(tool: ActiveWorldTool): WorldHudOverlayState = if (tool == ActiveWorldTool.NONE) {
        copy(activeTool = ActiveWorldTool.NONE)
    } else {
        copy(
            activeTool = tool,
            hasSelectedPick = false,
            camControlsExpanded = false,
            showHoverPopover = false,
            hudEditLayoutMode = false,
            hud2dEditLayoutMode = false,
            chatMiniFeedExpanded = false,
        )
    }

    fun toggleTool(tool: ActiveWorldTool): WorldHudOverlayState = if (activeTool == tool) {
        copy(activeTool = ActiveWorldTool.NONE)
    } else {
        openTool(tool)
    }

    fun openPick(): WorldHudOverlayState = copy(
        hasSelectedPick = true,
        activeTool = ActiveWorldTool.NONE,
        camControlsExpanded = false,
        showHoverPopover = false,
        hudEditLayoutMode = false,
        hud2dEditLayoutMode = false,
        chatMiniFeedExpanded = false,
    )

    fun setCameraControlsExpanded(expanded: Boolean): WorldHudOverlayState = if (expanded) {
        copy(
            camControlsExpanded = true,
            activeTool = ActiveWorldTool.NONE,
            hasSelectedPick = false,
            hudEditLayoutMode = false,
            hud2dEditLayoutMode = false,
            chatMiniFeedExpanded = false,
        )
    } else {
        copy(
            camControlsExpanded = false,
            showHoverPopover = false,
        )
    }

    fun setChatMiniFeedExpanded(expanded: Boolean): WorldHudOverlayState = if (expanded) {
        copy(
            chatMiniFeedExpanded = true,
            activeTool = ActiveWorldTool.NONE,
            hasSelectedPick = false,
            camControlsExpanded = false,
            showHoverPopover = false,
            hudEditLayoutMode = false,
            hud2dEditLayoutMode = false,
        )
    } else {
        copy(chatMiniFeedExpanded = false)
    }

    fun enterHudEditLayoutMode(): WorldHudOverlayState = copy(
        hudEditLayoutMode = true,
        hud2dEditLayoutMode = false,
        activeTool = ActiveWorldTool.NONE,
        hasSelectedPick = false,
        camControlsExpanded = false,
        showHoverPopover = false,
        hudMenuOpen = false,
        diagnosticPickMode = false,
        chatMiniFeedExpanded = false,
    )

    fun exitHudEditLayoutMode(): WorldHudOverlayState = copy(hudEditLayoutMode = false)

    fun enterHud2dEditLayoutMode(): WorldHudOverlayState = copy(
        hud2dEditLayoutMode = true,
        hudEditLayoutMode = false,
        activeTool = ActiveWorldTool.NONE,
        hasSelectedPick = false,
        camControlsExpanded = false,
        showHoverPopover = false,
        hudMenuOpen = false,
        diagnosticPickMode = false,
        chatMiniFeedExpanded = false,
    )

    fun exitHud2dEditLayoutMode(): WorldHudOverlayState = copy(hud2dEditLayoutMode = false)
}

fun shouldShowHud2dSnapGridOverlay(
    zenMode: Boolean,
    hud2dEditLayoutMode: Boolean,
    hudEditLayoutMode: Boolean = false,
    activeTool: ActiveWorldTool = ActiveWorldTool.NONE,
    hasSelectedPick: Boolean = false,
    camControlsExpanded: Boolean = false,
    chatMiniFeedExpanded: Boolean = false,
): Boolean = !zenMode &&
    hud2dEditLayoutMode &&
    !hudEditLayoutMode &&
    activeTool == ActiveWorldTool.NONE &&
    !hasSelectedPick &&
    !camControlsExpanded &&
    !chatMiniFeedExpanded

/**
 * Pure, JVM-testable visibility guard for `WorldDockedOverlayBand`.
 *
 * Suppresses the docked overlay band (Stand Up button, Build Studio face dropper bar, Quick-Touch
 * banner, object action sheet, and docked tool host) during Zen mode, AR passthrough HUD, 2D HUD
 * layout editing, UI snapshot capture, snapshot preview, and 360 panorama capture, as well as when
 * no docked band content is active.
 */
fun shouldShowWorldDockedOverlayBand(
    zenMode: Boolean,
    showArPassthroughHud: Boolean,
    hud2dEditLayoutMode: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean,
    showSnapshotPreview: Boolean,
    capturing360: Boolean,
    isSeated: Boolean,
    hasQuickTouchBanner: Boolean,
    hasSelectedPick: Boolean,
    dockedViewportHostActive: Boolean,
): Boolean = !zenMode &&
    !showArPassthroughHud &&
    !hud2dEditLayoutMode &&
    !isHidingCaptureOverlaysForSnapshot &&
    !showSnapshotPreview &&
    !capturing360 &&
    (isSeated || hasQuickTouchBanner || hasSelectedPick || dockedViewportHostActive)

/**
 * Pure, JVM-testable visibility guard for `dockedViewportHostActive`.
 *
 * Keeps docked viewport tools, expanded camera controls, trailing docked drawers, and hoisted
 * desktop tool drawers inactive during Zen mode, object picks, snapshot preview, UI snapshot
 * capture, 360 panorama capture, and 2D HUD layout editing.
 */
fun shouldShowDockedViewportHost(
    zenMode: Boolean,
    hasSelectedPick: Boolean,
    showSnapshotPreview: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean,
    capturing360: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeTool: ActiveWorldTool,
    camControlsExpanded: Boolean,
): Boolean = !zenMode &&
    !hasSelectedPick &&
    !showSnapshotPreview &&
    !isHidingCaptureOverlaysForSnapshot &&
    !capturing360 &&
    !hud2dEditLayoutMode &&
    (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT || camControlsExpanded)

/**
 * Single-item priority banner kinds rendered in the Top-Center HUD slot of [WorldScreen].
 * Ordered strictly from highest to lowest priority so overlapping status banners never stack.
 */
enum class TopCenterBannerKind {
    HUD_ADJUST,
    HUD_2D_LAYOUT_EDIT,
    DIAGNOSTIC_PICK,
    MCP_APPROVAL,
    LOVENSE_CONSENT,
    GRIEF_GUARD,
    SAFE_ARRIVAL,
    REGION_BORDER_GUARD,
    CROWD_DIET,
    FRIENDS_ONLY,
    PARCEL_OBJECT_HIGHLIGHT,
    RENDER_FALLBACK,
    LAND_WATCHDOG,
    AUTOPILOT,
    CAPTURE_STATUS,
    WORLD_FROZEN,
    TRY_ON_SANDBOX,
    CAMERA_RESET,
}

/** Pure, JVM-testable priority resolver for the World HUD top-center banner slot. */
object WorldHudBannerQueue {
    fun selectHighestPriority(
        hudAdjustActive: Boolean = false,
        hud2dLayoutEditActive: Boolean = false,
        diagnosticPickActive: Boolean = false,
        mcpApprovalPending: Boolean = false,
        lovenseConsentPending: Boolean = false,
        griefGuardBannerVisible: Boolean = false,
        safeArrivalActive: Boolean = false,
        regionBorderGuardVisible: Boolean = false,
        crowdDietActive: Boolean = false,
        friendsOnlyActive: Boolean = false,
        parcelObjectHighlightActive: Boolean = false,
        renderFallbackVisible: Boolean = false,
        landQuotaBannerVisible: Boolean = false,
        autopilotActive: Boolean = false,
        captureStatusVisible: Boolean = false,
        worldFrozen: Boolean = false,
        tryOnSandboxActive: Boolean = false,
        cameraDecoupled: Boolean = false,
    ): TopCenterBannerKind? = when {
        hudAdjustActive -> TopCenterBannerKind.HUD_ADJUST
        hud2dLayoutEditActive -> TopCenterBannerKind.HUD_2D_LAYOUT_EDIT
        diagnosticPickActive -> TopCenterBannerKind.DIAGNOSTIC_PICK
        mcpApprovalPending -> TopCenterBannerKind.MCP_APPROVAL
        lovenseConsentPending -> TopCenterBannerKind.LOVENSE_CONSENT
        griefGuardBannerVisible -> TopCenterBannerKind.GRIEF_GUARD
        safeArrivalActive -> TopCenterBannerKind.SAFE_ARRIVAL
        regionBorderGuardVisible -> TopCenterBannerKind.REGION_BORDER_GUARD
        crowdDietActive -> TopCenterBannerKind.CROWD_DIET
        friendsOnlyActive -> TopCenterBannerKind.FRIENDS_ONLY
        parcelObjectHighlightActive -> TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT
        renderFallbackVisible -> TopCenterBannerKind.RENDER_FALLBACK
        landQuotaBannerVisible -> TopCenterBannerKind.LAND_WATCHDOG
        autopilotActive -> TopCenterBannerKind.AUTOPILOT
        captureStatusVisible -> TopCenterBannerKind.CAPTURE_STATUS
        worldFrozen -> TopCenterBannerKind.WORLD_FROZEN
        tryOnSandboxActive -> TopCenterBannerKind.TRY_ON_SANDBOX
        cameraDecoupled -> TopCenterBannerKind.CAMERA_RESET
        else -> null
    }
}
