package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens

val HUD_MIN_TOUCH_TARGET: Dp = 48.dp
val HUD_SLOT_VERTICAL_GUTTER: Dp = 8.dp
val HUD_SLOT_HORIZONTAL_GUTTER: Dp = 8.dp
val HUD_MIN_TOP_BAR_HEIGHT: Dp = 58.dp
val HUD_MIN_BOTTOM_BAR_HEIGHT: Dp = 62.dp
val HUD_HIDDEN_BOTTOM_CLEARANCE: Dp = 16.dp
val HUD_MIN_TOP_END_WIDTH: Dp = 56.dp
val HUD_MIN_TOP_BANNER_HEIGHT: Dp = 48.dp
val HUD_COMPACT_PHONE_MAX_WIDTH: Dp = COMPACT_PHONE_MAX_WIDTH_DP.dp
val HUD_TABLET_MIN_WIDTH: Dp = TABLET_HUD_MIN_WIDTH_DP.dp
val HUD_DESKTOP_MIN_WIDTH: Dp = WIDE_SPLIT_MIN_WIDTH_DP.dp
val HUD_SHORT_VIEWPORT_MAX_HEIGHT: Dp = 480.dp
val HUD_NARROW_ACTION_STACK_MAX_WIDTH: Dp = 430.dp
val HUD_COMPACT_MINIMAP_MAX_WIDTH: Dp = 420.dp
val HUD_COMPACT_CHAT_BAR_MAX_WIDTH: Dp = 420.dp
val HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH: Dp = 360.dp
val HUD_CHAT_BAR_MAX_WIDTH: Dp = 680.dp
val HUD_CHAT_BAR_MIN_WIDTH: Dp = 240.dp
val HUD_MINIMAP_MIN_WIDTH: Dp = 120.dp
val HUD_MINIMAP_COMPACT_WIDTH: Dp = 168.dp
val HUD_MINIMAP_STANDARD_WIDTH: Dp = 196.dp
val HUD_MINIMAP_COMPACT_CANVAS: Dp = 140.dp
val HUD_MINIMAP_STANDARD_CANVAS: Dp = 160.dp
val HUD_MINIMAP_MIN_CANVAS: Dp = 88.dp
const val HUD_MINIMAP_LABEL_SMALL_LINE_HEIGHT_DP: Float = 16f
const val HUD_MINIMAP_LARGE_TYPE_LABEL_SMALL_LINE_HEIGHT_DP: Float = 22f
val HUD_MINIMAP_BOTTOM_CHIP_ICON_SIZE_DP: Dp = 16.dp
const val HUD_MINIMAP_BOTTOM_CHIP_SHORT_LABEL_WIDTH_DP: Float = 24f
val HUD_MINIMAP_COLLAPSED_PILL_VERTICAL_PADDING: Dp = 4.dp
val HUD_MINIMAP_COLLAPSED_PILL_HORIZONTAL_PADDING: Dp = 12.dp
val HUD_MINIMAP_COLLAPSED_PILL_HEIGHT: Dp = HUD_MIN_TOUCH_TARGET
val HUD_STAND_BUTTON_WIDTH: Dp = 128.dp
val HUD_STAND_BUTTON_HEIGHT: Dp = HUD_MIN_TOUCH_TARGET
val HUD_SEATED_STAND_BUTTON_CLEARANCE: Dp = HUD_STAND_BUTTON_HEIGHT + HUD_SLOT_VERTICAL_GUTTER
val HUD_MACRO_STRIP_MAX_WIDTH: Dp = 380.dp
val HUD_MACRO_STRIP_VERTICAL_ROW_PADDING: Dp = 8.dp
val HUD_BOTTOM_CLUSTER_EDGE_PADDING: Dp = 12.dp
val HUD_SHORT_JOYSTICK_DIAMETER: Dp = 88.dp
val HUD_COMPACT_JOYSTICK_DIAMETER: Dp = 96.dp
val HUD_STANDARD_JOYSTICK_DIAMETER: Dp = 136.dp
val HUD_VEHICLE_COCKPIT_COMPACT_MIN_WIDTH: Dp = 216.dp
val HUD_VEHICLE_COCKPIT_MAX_WIDTH: Dp = 304.dp
val HUD_VEHICLE_COCKPIT_ESTIMATED_HEIGHT: Dp = 352.dp

/**
 * Resolved 2D size budget for [VehicleCockpitOverlay], keeping the cockpit disjoint from
 * the opposing `ACTION_CLUSTER`, top HUD bar, active top-center banner, and foldable hinge.
 */
data class VehicleCockpitBudget(
    val maxWidthDp: Dp,
    val maxHeightDp: Dp,
    val topClearanceDp: Dp,
)

/**
 * Computes the maximum width, maximum height, and required top clearance for
 * `VehicleCockpitOverlay` so it stays disjoint from the seated `ACTION_CLUSTER`, top bar,
 * active `WorldTopCenterBannerSlot`, side toolbars/drawers, and foldable hinge panes.
 */
fun computeVehicleCockpitBudget(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    hudTopClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    hudBottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    activeTopBanner: Boolean = false,
    activeTopBannerHeightDp: Dp = 0.dp,
    actionClusterWidthDp: Dp = 156.dp,
    actionClusterVisible: Boolean = true,
    horizontalEdgeInsetDp: Dp = HUD_BOTTOM_CLUSTER_EDGE_PADDING,
    extraHorizontalInsetDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    trailingDrawerClearanceDp: Dp = 0.dp,
    oneHandedOuterStackWidthDp: Dp? = null,
    oneHandedPadMaxHeightDp: Dp? = null,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics? = null,
    bookLeadingPaneWidthDp: Dp? = null,
    maxWidthCapDp: Dp = HUD_VEHICLE_COCKPIT_MAX_WIDTH,
): VehicleCockpitBudget {
    val safeViewportWidth = viewportWidthDp.takeIf { it.value.isFinite() }?.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        ?: HUD_MIN_TOUCH_TARGET
    val safeViewportHeight = viewportHeightDp.takeIf { it.value.isFinite() }?.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        ?: HUD_MIN_TOUCH_TARGET
    val safeTopClearance = hudTopClearanceDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeBottomClearance = hudBottomClearanceDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeBannerHeight = activeTopBannerHeightDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeActionWidth = actionClusterWidthDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeEdgeInset = horizontalEdgeInsetDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeExtraH = extraHorizontalInsetDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeSideStart = sideToolbarStartClearanceDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeSideEnd = sideToolbarEndClearanceDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeTrailing = trailingDrawerClearanceDp.takeIf { it.value.isFinite() }?.coerceAtLeast(0.dp) ?: 0.dp
    val safeMaxWidthCap = maxWidthCapDp.takeIf { it.value.isFinite() }?.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
        ?: HUD_VEHICLE_COCKPIT_MAX_WIDTH

    val explicitBookWidth = bookLeadingPaneWidthDp?.takeIf { it.value.isFinite() && it > 0.dp }
    val foldableBookWidth = foldableSafePanes?.takeIf { it.isBookConstrained && it.bottomPaneWidthDp > 0.dp }?.bottomPaneWidthDp
    val isBookConstrained = explicitBookWidth != null || foldableBookWidth != null
    val activePaneWidth = listOfNotNull(safeViewportWidth, explicitBookWidth, foldableBookWidth).min()

    val activePaneHeight = if (foldableSafePanes?.isTabletopConstrained == true && foldableSafePanes.bottomPaneHeightDp > 0.dp) {
        foldableSafePanes.bottomPaneHeightDp
    } else {
        safeViewportHeight
    }

    val baseHorizontalInset = safeEdgeInset + safeExtraH
    val startClearance = maxOf(baseHorizontalInset, safeSideStart)
    val endClearance = if (isBookConstrained) {
        maxOf(baseHorizontalInset, safeSideEnd)
    } else {
        maxOf(baseHorizontalInset, safeTrailing, safeSideEnd)
    }

    val safeOneHandedWidth = oneHandedOuterStackWidthDp?.takeIf { it.value.isFinite() && it > 0.dp }
    val availableWidth = if (safeOneHandedWidth != null) {
        minOf(
            (activePaneWidth - startClearance - endClearance).coerceAtLeast(HUD_MIN_TOUCH_TARGET),
            safeOneHandedWidth,
        )
    } else {
        val actionReserve = if (actionClusterVisible && safeActionWidth > 0.dp) {
            safeActionWidth + HUD_SLOT_HORIZONTAL_GUTTER
        } else {
            0.dp
        }
        (activePaneWidth - startClearance - endClearance - actionReserve).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    }
    val maxWidthDp = minOf(availableWidth, safeMaxWidthCap).coerceAtLeast(HUD_MIN_TOUCH_TARGET)

    val effectiveBannerHeight = if (activeTopBanner || safeBannerHeight > 0.dp) {
        maxOf(safeBannerHeight, HUD_MIN_TOP_BANNER_HEIGHT)
    } else {
        0.dp
    }
    val topClearanceDp = safeTopClearance + effectiveBannerHeight + HUD_SLOT_VERTICAL_GUTTER
    val availableHeight = (activePaneHeight - topClearanceDp - safeBottomClearance)
        .coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val safeOneHandedHeight = oneHandedPadMaxHeightDp?.takeIf { it.value.isFinite() && it > 0.dp }
    val maxHeightDp = if (safeOneHandedHeight != null) {
        minOf(availableHeight, safeOneHandedHeight).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    } else {
        availableHeight
    }

    return VehicleCockpitBudget(
        maxWidthDp = maxWidthDp,
        maxHeightDp = maxHeightDp,
        topClearanceDp = topClearanceDp,
    )
}

const val HUD_CHIP_ICON_SIZE_DP: Float = 16f
const val HUD_SLT_CLOCK_BOTH_LABEL_WIDTH_DP: Float = 106f

/**
 * Resolved start and top container insets for the top-essentials HUD cluster, shared by
 * [WorldHudTopOverlay] and [WorldHudSlotLayout] so Compose padding and clearance math stay in sync.
 */
data class TopEssentialsContainerInsets(
    val startPadding: Dp,
    val topPadding: Dp,
)

fun resolveTopEssentialsContainerInsets(
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    extraHudPadH: Dp = 0.dp,
    extraHudPadTop: Dp = 0.dp,
): TopEssentialsContainerInsets = TopEssentialsContainerInsets(
    startPadding = densityTokens.textButtonHorizontalPadding + extraHudPadH,
    topPadding = densityTokens.menuItemVerticalPadding + extraHudPadTop,
)

/**
 * Canonical registry for default (idle) chips rendered in Slot 1 (`WorldHudTopEssentialsChips`).
 *
 * Both [WorldHudTopEssentialsChips] and [WorldHudSlotLayout] derive their idle top-start bar
 * definitions from [defaultTopEssentialsChips] so rendered chips and chrome-budget / slot-geometry
 * math stay in lockstep.
 */
enum class DefaultTopEssentialsChip(
    val testTag: String,
    val estimatedLabelWidthDp: Float,
    val tabletOnly: Boolean = false,
    val hasLeadingIcon: Boolean = true,
) {
    SOUND(
        testTag = "world_sound_hud_pill",
        estimatedLabelWidthDp = 32f,
    ),
    QUICK_PREFS(
        testTag = "world_quick_prefs_chip",
        estimatedLabelWidthDp = 30f,
    ),
    TOOLS_MENU(
        testTag = "world_tools_menu_chip",
        estimatedLabelWidthDp = 30f,
    ),
    SLT_CLOCK(
        testTag = "world_slt_clock_chip",
        estimatedLabelWidthDp = 56f,
        tabletOnly = true,
        hasLeadingIcon = false,
    ),
    ;

    /**
     * Resolves the unscaled label width estimate in dp for the active [clockDisplayMode].
     *
     * [SLT_CLOCK] formats a 9-character `HH:mm SLT` label (`56dp`) in [ClockDisplayMode.LOCAL]
     * and [ClockDisplayMode.SLT], and a 17-character `HH:mm SLT / HH:mm` label
     * ([HUD_SLT_CLOCK_BOTH_LABEL_WIDTH_DP] = `106dp`) in [ClockDisplayMode.BOTH].
     */
    fun estimatedLabelWidthDp(
        clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    ): Float = when (this) {
        SLT_CLOCK -> when (clockDisplayMode) {
            ClockDisplayMode.LOCAL,
            ClockDisplayMode.SLT,
            -> estimatedLabelWidthDp

            ClockDisplayMode.BOTH -> HUD_SLT_CLOCK_BOTH_LABEL_WIDTH_DP
        }

        else -> estimatedLabelWidthDp
    }

    /**
     * Estimates rendered chip width in dp from [ThemedHudChip]'s density-driven horizontal padding,
     * optional leading `16dp` icon and icon-to-label gap, and font-scaled label width, preserving
     * the `48dp` minimum touch-target floor.
     */
    fun estimatedWidthDp(
        densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
        fontScale: Float = 1f,
        clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    ): Float {
        val safeFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(0.5f) ?: 1f
        val iconChromeWidth = if (hasLeadingIcon) {
            HUD_CHIP_ICON_SIZE_DP + densityTokens.hudChipIconGap.value
        } else {
            0f
        }
        val chromeWidth = (densityTokens.hudChipHorizontalPadding.value * 2f) + iconChromeWidth
        val labelWidth = estimatedLabelWidthDp(clockDisplayMode = clockDisplayMode) * safeFontScale
        return (chromeWidth + labelWidth).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    }
}

fun defaultTopEssentialsChips(isTabletViewport: Boolean): List<DefaultTopEssentialsChip> = if (isTabletViewport) {
    DefaultTopEssentialsChip.entries
} else {
    DefaultTopEssentialsChip.entries.filterNot { it.tabletOnly }
}

/**
 * Estimates the total single-row width in dp of the idle top-start essentials chip strip for
 * [isTabletViewport], accounting for density tokens, font scaling, inter-chip spacing, and the
 * active [clockDisplayMode].
 */
fun estimateDefaultTopEssentialsStripWidthDp(
    isTabletViewport: Boolean,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
    spacingDp: Dp = 6.dp,
): Dp {
    val chips = defaultTopEssentialsChips(isTabletViewport = isTabletViewport)
    if (chips.isEmpty()) return 0.dp
    val densityTokens = LookResolver.densityTokensFor(densityProfile)
    val chipsTotal = chips.sumOf { chip ->
        chip.estimatedWidthDp(
            densityTokens = densityTokens,
            fontScale = fontScale,
            clockDisplayMode = clockDisplayMode,
        ).toDouble()
    }.toFloat()
    val gapsTotal = (chips.size - 1).coerceAtLeast(0) * spacingDp.value.coerceAtLeast(0f)
    return (chipsTotal + gapsTotal).dp
}

val HUD_PERF_OVERLAY_MIN_WIDTH: Dp = 148.dp
const val ONE_HANDED_LOWER_HUD_TOP_PADDING: Float = HudLayout.MAX_EDGE_PADDING
val HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH: Dp = 112.dp
val HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH: Dp = 48.dp

/**
 * Resolves the effective [OneHandedHudMode] for the active viewport.
 *
 * One-handed thumb-arc docking activates only on flat compact portrait phones
 * (`isCompactPhone && isPortrait && splitMode == SplitCockpitMode.NONE`) and is
 * automatically suspended on landscape phones, tablets, foldables in book/tabletop
 * posture, desktop floaters, or while 2D Layout Edit mode is active.
 */
fun resolveEffectiveOneHandedHudMode(
    requestedMode: OneHandedHudMode,
    windowClass: LinkpointWindowClass,
    hud2dEditLayoutMode: Boolean = false,
): OneHandedHudMode {
    if (!requestedMode.isActive || hud2dEditLayoutMode) return OneHandedHudMode.OFF
    val eligible = windowClass.isCompactPhone &&
        windowClass.isPortrait &&
        windowClass.splitMode == SplitCockpitMode.NONE
    return if (eligible) requestedMode else OneHandedHudMode.OFF
}
val HUD_PERF_OVERLAY_MAX_WIDTH: Dp = 360.dp
const val HUD_PERF_OVERLAY_MAX_HEIGHT_FRACTION: Float = 0.45f
val HUD_DOCKED_SIDE_DRAWER_WIDTH: Dp = 340.dp
val HUD_DOCKED_CONTENT_READER_DRAWER_WIDTH: Dp = 480.dp
val HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MIN_WIDTH: Dp = 384.dp
val HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_MAX_WIDTH: Dp = 460.dp
val HUD_DOCKED_CREATIVE_STUDIO_MAX_WIDTH: Dp = 720.dp
val HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_LIVE_VIEWPORT_FLOOR: Dp = 196.dp
val HUD_DOCKED_CREATIVE_STUDIO_WIDE_LIVE_VIEWPORT_FLOOR: Dp = 360.dp
const val HUD_DOCKED_CREATIVE_STUDIO_MEDIUM_WIDTH_FRACTION: Float = 0.62f
const val HUD_DOCKED_CREATIVE_STUDIO_WIDE_WIDTH_FRACTION: Float = 0.55f
val HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH: Dp = 560.dp
val HUD_DOCKED_SIDE_DRAWER_MARGIN: Dp = 12.dp
val HUD_TOP_BANNER_MIN_CLEAR_SPAN: Dp = 200.dp

/** Resolved 2D size budget for [WorldMinimapOverlay] given viewport width and open vertical gap. */
data class WorldMinimapBudget(
    val widthDp: Dp,
    val canvasSizeDp: Dp,
    val totalHeightDp: Dp,
    val collapsedToPill: Boolean,
    val showHintLine: Boolean = !collapsedToPill,
)

/**
 * Shared pure-Kotlin chrome height model for [WorldMinimapOverlay] and [computeMinimapBudget]
 * so header stacking, density spacing, font scaling, recenter chip, hint line, and collapsed
 * pill heights stay in exact lockstep.
 */
data class WorldMinimapChromeMetrics(
    val stackExpandedHeader: Boolean,
    val stackCollapsedHeader: Boolean,
    val stackBottomControls: Boolean = false,
    val expandedHeaderHeightDp: Dp,
    val expandedChromeWithoutHintDp: Dp,
    val hintLineHeightWithGapDp: Dp,
    val expandedChromeWithHintDp: Dp,
    val collapsedPillHeightDp: Dp,
)

/**
 * Scales an interactive HUD touch target dimension while enforcing the hard [HUD_MIN_TOUCH_TARGET]
 * (`48.dp`) minimum floor even when a cluster is scaled down to 75%.
 */
fun computeScaledTouchTargetDp(
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    baseDp: Dp = HUD_MIN_TOUCH_TARGET,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return (baseDp.value * clampedScale).dp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
}

/** Scales inter-item HUD cluster spacing smoothly while keeping gutters legible and non-overlapping. */
fun computeScaledHudSpacingDp(
    baseSpacing: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    minSpacing: Dp = 4.dp,
    maxSpacing: Dp = 10.dp,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return (baseSpacing.value * clampedScale).dp.coerceIn(minSpacing, maxSpacing)
}

/**
 * Computes the touch joystick diameter from viewport width, viewport height, and the user's
 * 2D Movement Pad cluster scale (`0.75f..1.40f`), clamped safely against viewport bounds,
 * edge insets, gutters, and the 48dp touch-target floor.
 */
fun computeJoystickDiameter(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    extraBottomInsetDp: Dp = 0.dp,
): Dp {
    val base = when {
        viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT -> HUD_SHORT_JOYSTICK_DIAMETER
        viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH -> HUD_COMPACT_JOYSTICK_DIAMETER
        else -> HUD_STANDARD_JOYSTICK_DIAMETER
    }
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val scaled = (base.value * clampedScale).dp
    val maxHorizontal = (
        viewportWidthDp - (12.dp + extraHorizontalInsetDp) * 2 - HUD_SLOT_HORIZONTAL_GUTTER - 156.dp
        ).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val maxVertical = (
        viewportHeightDp - HUD_MIN_TOP_BAR_HEIGHT - HUD_MIN_BOTTOM_BAR_HEIGHT - HUD_SLOT_VERTICAL_GUTTER * 3 - extraBottomInsetDp - 56.dp
        ).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val safeMax = minOf(maxHorizontal, maxVertical).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    return scaled.coerceIn(HUD_MIN_TOUCH_TARGET, safeMax)
}

/**
 * Computes the individual D-pad button size from viewport dimensions and [scale], preserving
 * the hard `48.dp` touch target floor while preventing the 3x3 D-pad from colliding with
 * neighboring HUD slots.
 */
fun computeDpadButtonSizeDp(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    extraBottomInsetDp: Dp = 0.dp,
): Dp {
    val desired = computeScaledTouchTargetDp(scale = scale)
    val maxPadWidth = (
        viewportWidthDp - (12.dp + extraHorizontalInsetDp) * 2 - HUD_SLOT_HORIZONTAL_GUTTER - 156.dp
        ).coerceAtLeast(152.dp)
    val maxBtnW = ((maxPadWidth - 8.dp) / 3f).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val maxPadHeight = (
        viewportHeightDp - HUD_MIN_TOP_BAR_HEIGHT - HUD_MIN_BOTTOM_BAR_HEIGHT - HUD_SLOT_VERTICAL_GUTTER * 3 - extraBottomInsetDp - 64.dp
        ).coerceAtLeast(152.dp)
    val maxBtnH = ((maxPadHeight - 8.dp) / 3f).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val safeMax = minOf(maxBtnW, maxBtnH).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    return desired.coerceIn(HUD_MIN_TOUCH_TARGET, safeMax)
}

/**
 * Returns true only when both viewport dimensions qualify for tablet HUD chrome
 * (`>= 800.dp` wide and `>= 480.dp` tall), preventing short landscape phones from
 * unlocking tablet-only top chips and the 3-button joystick toolbar.
 */
fun isTabletHudViewport(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
): Boolean = viewportWidthDp >= HUD_TABLET_MIN_WIDTH && viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT

/**
 * Returns true when the viewport qualifies for desktop HUD chrome (`>= 840.dp` wide and
 * `>= 480.dp` tall), enabling the non-modal floating [DesktopCameraHud] and desktop taskbar
 * toggle while keeping compact phone/tablet camera sheets unchanged below the desktop breakpoint.
 */
fun isDesktopHudViewport(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
): Boolean = viewportWidthDp >= HUD_DESKTOP_MIN_WIDTH && viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT

/**
 * Resolved hinge-safe top and bottom overlay pane metrics for World HUD slots, computed once from
 * [WindowPostureState] via [resolveHingeSafeOverlayPane] and [computeHingeSplitGeometry].
 *
 * When [isConstrained] is `false` (`FLAT` posture or unusable hinge geometry), both panes match
 * the full viewport verbatim so flat layout calculations are unchanged.
 */
data class WorldHudFoldableSafePaneMetrics(
    val topSafePanePx: ModalSafePanePx,
    val bottomSafePanePx: ModalSafePanePx,
    val topPaneWidthDp: Dp,
    val topPaneHeightDp: Dp,
    val bottomPaneWidthDp: Dp,
    val bottomPaneHeightDp: Dp,
    val bottomPaneTopDp: Dp,
) {
    val isConstrained: Boolean
        get() = topSafePanePx.isConstrained || bottomSafePanePx.isConstrained

    val postureKind: DevicePostureKind
        get() = when {
            bottomSafePanePx.isConstrained -> bottomSafePanePx.postureKind
            topSafePanePx.isConstrained -> topSafePanePx.postureKind
            else -> DevicePostureKind.FLAT
        }

    val isBookConstrained: Boolean
        get() = isConstrained && postureKind == DevicePostureKind.BOOK

    val isTabletopConstrained: Boolean
        get() = isConstrained && postureKind == DevicePostureKind.TABLETOP

    companion object {
        fun unconstrained(
            viewportWidthDp: Dp = 0.dp,
            viewportHeightDp: Dp = 0.dp,
        ): WorldHudFoldableSafePaneMetrics {
            val safeW = viewportWidthDp.coerceAtLeast(0.dp)
            val safeH = viewportHeightDp.coerceAtLeast(0.dp)
            val fullPane = ModalSafePanePx(
                leftPx = 0f,
                topPx = 0f,
                widthPx = safeW.value,
                heightPx = safeH.value,
                isConstrained = false,
                postureKind = DevicePostureKind.FLAT,
            )
            return WorldHudFoldableSafePaneMetrics(
                topSafePanePx = fullPane,
                bottomSafePanePx = fullPane,
                topPaneWidthDp = safeW,
                topPaneHeightDp = safeH,
                bottomPaneWidthDp = safeW,
                bottomPaneHeightDp = safeH,
                bottomPaneTopDp = 0.dp,
            )
        }
    }
}

/**
 * Pure, JVM-testable resolver computing top and bottom hinge-safe pane metrics for World HUD
 * overlay hosts by delegating to [resolveHingeSafeOverlayPane] (and [computeHingeSplitGeometry]).
 */
fun resolveWorldHudFoldableSafePaneMetrics(
    posture: WindowPostureState,
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    density: Float = 1f,
    containerOriginXPx: Float = 0f,
    containerOriginYPx: Float = 0f,
    minPaneSizeDp: Dp = DEFAULT_MIN_PANE_SIZE_DP.dp,
): WorldHudFoldableSafePaneMetrics {
    val safeWidthDp = viewportWidthDp.coerceAtLeast(0.dp)
    val safeHeightDp = viewportHeightDp.coerceAtLeast(0.dp)
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val containerWidthPx = safeWidthDp.value * safeDensity
    val containerHeightPx = safeHeightDp.value * safeDensity
    val minHingeGapPx = resolveMinHingeGapDp(posture) * safeDensity
    val minPaneSizePx = minPaneSizeDp.coerceAtLeast(0.dp).value * safeDensity

    val topPane = resolveHingeSafeOverlayPane(
        posture = posture,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        layoutDirection = layoutDirection,
        density = safeDensity,
        minHingeGapPx = minHingeGapPx,
        minPaneSizePx = minPaneSizePx,
        containerOriginX = containerOriginXPx,
        containerOriginY = containerOriginYPx,
    )
    val bottomPane = resolveHingeSafeOverlayPane(
        posture = posture,
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
        verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
        layoutDirection = layoutDirection,
        density = safeDensity,
        minHingeGapPx = minHingeGapPx,
        minPaneSizePx = minPaneSizePx,
        containerOriginX = containerOriginXPx,
        containerOriginY = containerOriginYPx,
    )
    return WorldHudFoldableSafePaneMetrics(
        topSafePanePx = topPane,
        bottomSafePanePx = bottomPane,
        topPaneWidthDp = (topPane.widthPx / safeDensity).dp,
        topPaneHeightDp = (topPane.heightPx / safeDensity).dp,
        bottomPaneWidthDp = (bottomPane.widthPx / safeDensity).dp,
        bottomPaneHeightDp = (bottomPane.heightPx / safeDensity).dp,
        bottomPaneTopDp = (bottomPane.topPx / safeDensity).dp,
    )
}

/**
 * Clamps a bottom-anchored overlay's bottom padding against [paneHeightDp] during `TABLETOP`
 * posture so the overlay remains visible inside the lower pane with at least [minVisibleHeightDp]
 * of vertical room below the horizontal hinge. In non-tabletop postures, returns [bottomPaddingDp]
 * unchanged.
 */
fun clampTabletopOverlayBottomPaddingDp(
    bottomPaddingDp: Dp,
    paneHeightDp: Dp,
    isTabletopConstrained: Boolean,
    minVisibleHeightDp: Dp = HUD_MIN_TOUCH_TARGET,
): Dp = if (isTabletopConstrained) {
    bottomPaddingDp.coerceAtMost((paneHeightDp - minVisibleHeightDp).coerceAtLeast(0.dp))
} else {
    bottomPaddingDp
}
