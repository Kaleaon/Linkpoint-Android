package app.linkpoint.viewer.ui

import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.clampMetadataFontSize
import app.linkpoint.viewer.theme.clampMetadataLineHeight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil

internal val HUD_MIN_TOUCH_TARGET: Dp = 48.dp
internal val HUD_SLOT_VERTICAL_GUTTER: Dp = 8.dp
internal val HUD_SLOT_HORIZONTAL_GUTTER: Dp = 8.dp
internal val HUD_MIN_TOP_BAR_HEIGHT: Dp = 58.dp
internal val HUD_MIN_BOTTOM_BAR_HEIGHT: Dp = 62.dp
internal val HUD_HIDDEN_BOTTOM_CLEARANCE: Dp = 16.dp
internal val HUD_MIN_TOP_END_WIDTH: Dp = 56.dp
internal val HUD_MIN_TOP_BANNER_HEIGHT: Dp = 48.dp
internal val HUD_COMPACT_PHONE_MAX_WIDTH: Dp = COMPACT_PHONE_MAX_WIDTH_DP.dp
internal val HUD_TABLET_MIN_WIDTH: Dp = TABLET_HUD_MIN_WIDTH_DP.dp
internal val HUD_DESKTOP_MIN_WIDTH: Dp = WIDE_SPLIT_MIN_WIDTH_DP.dp
internal val HUD_SHORT_VIEWPORT_MAX_HEIGHT: Dp = 480.dp
internal val HUD_NARROW_ACTION_STACK_MAX_WIDTH: Dp = 430.dp
internal val HUD_COMPACT_MINIMAP_MAX_WIDTH: Dp = 420.dp
internal val HUD_COMPACT_CHAT_BAR_MAX_WIDTH: Dp = 420.dp
internal val HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH: Dp = 360.dp
internal val HUD_CHAT_BAR_MAX_WIDTH: Dp = 680.dp
internal val HUD_CHAT_BAR_MIN_WIDTH: Dp = 240.dp
internal val HUD_MINIMAP_MIN_WIDTH: Dp = 120.dp
internal val HUD_MINIMAP_COMPACT_WIDTH: Dp = 168.dp
internal val HUD_MINIMAP_STANDARD_WIDTH: Dp = 196.dp
internal val HUD_MINIMAP_COMPACT_CANVAS: Dp = 140.dp
internal val HUD_MINIMAP_STANDARD_CANVAS: Dp = 160.dp
internal val HUD_MINIMAP_MIN_CANVAS: Dp = 88.dp
internal const val HUD_MINIMAP_LABEL_SMALL_LINE_HEIGHT_DP: Float = 16f
internal const val HUD_MINIMAP_LARGE_TYPE_LABEL_SMALL_LINE_HEIGHT_DP: Float = 22f
internal val HUD_MINIMAP_COLLAPSED_PILL_VERTICAL_PADDING: Dp = 4.dp
internal val HUD_MINIMAP_COLLAPSED_PILL_HORIZONTAL_PADDING: Dp = 12.dp
internal val HUD_MINIMAP_COLLAPSED_PILL_HEIGHT: Dp = HUD_MIN_TOUCH_TARGET
internal val HUD_STAND_BUTTON_WIDTH: Dp = 128.dp
internal val HUD_MACRO_STRIP_MAX_WIDTH: Dp = 380.dp
internal val HUD_MACRO_STRIP_FALLBACK_HEIGHT: Dp = 56.dp
internal val HUD_BOTTOM_CLUSTER_EDGE_PADDING: Dp = 12.dp
internal val HUD_SHORT_JOYSTICK_DIAMETER: Dp = 88.dp
internal val HUD_COMPACT_JOYSTICK_DIAMETER: Dp = 96.dp
internal val HUD_STANDARD_JOYSTICK_DIAMETER: Dp = 136.dp

internal const val HUD_CHIP_ICON_SIZE_DP: Float = 16f

/**
 * Resolved start and top container insets for the top-essentials HUD cluster, shared by
 * [WorldHudTopOverlay] and [WorldHudSlotLayout] so Compose padding and clearance math stay in sync.
 */
internal data class TopEssentialsContainerInsets(
    val startPadding: Dp,
    val topPadding: Dp,
)

internal fun resolveTopEssentialsContainerInsets(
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
internal enum class DefaultTopEssentialsChip(
    val testTag: String,
    val estimatedLabelWidthDp: Float,
    val tabletOnly: Boolean = false,
) {
    AUDIO_MUTE(
        testTag = "world_audio_mute_chip",
        estimatedLabelWidthDp = 48f,
        tabletOnly = true,
    ),
    VOICE(
        testTag = "voice_cockpit_pill",
        estimatedLabelWidthDp = 30f,
    ),
    QUICK_PREFS(
        testTag = "world_quick_prefs_chip",
        estimatedLabelWidthDp = 30f,
    ),
    TOOLS_MENU(
        testTag = "world_tools_menu_chip",
        estimatedLabelWidthDp = 30f,
    ),
    ;

    /**
     * Estimates rendered chip width in dp from [ThemedHudChip]'s density-driven horizontal padding,
     * leading `16dp` icon, icon-to-label gap, and font-scaled label width, preserving the `48dp`
     * minimum touch-target floor.
     */
    fun estimatedWidthDp(
        densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
        fontScale: Float = 1f,
    ): Float {
        val safeFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(0.5f) ?: 1f
        val chromeWidth = (densityTokens.hudChipHorizontalPadding.value * 2f) +
            HUD_CHIP_ICON_SIZE_DP +
            densityTokens.hudChipIconGap.value
        val labelWidth = estimatedLabelWidthDp * safeFontScale
        return (chromeWidth + labelWidth).coerceAtLeast(HUD_MIN_TOUCH_TARGET.value)
    }
}

internal fun defaultTopEssentialsChips(isTabletViewport: Boolean): List<DefaultTopEssentialsChip> = if (isTabletViewport) {
    DefaultTopEssentialsChip.entries
} else {
    DefaultTopEssentialsChip.entries.filterNot { it.tabletOnly }
}

internal fun estimateDefaultTopStartChipWidthsDp(
    isTabletViewport: Boolean,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
): List<Float> {
    val densityTokens = LookResolver.densityTokensFor(densityProfile)
    return defaultTopEssentialsChips(isTabletViewport = isTabletViewport).map { chip ->
        chip.estimatedWidthDp(densityTokens = densityTokens, fontScale = fontScale)
    }
}

internal val DEFAULT_TOP_START_CHIP_WIDTHS_DP: List<Float> =
    estimateDefaultTopStartChipWidthsDp(isTabletViewport = false)
internal val DEFAULT_TABLET_TOP_START_CHIP_WIDTHS_DP: List<Float> =
    estimateDefaultTopStartChipWidthsDp(isTabletViewport = true)
internal val HUD_PERF_OVERLAY_MIN_WIDTH: Dp = 148.dp
internal const val ONE_HANDED_LOWER_HUD_TOP_PADDING: Float = HudLayout.MAX_EDGE_PADDING
internal val HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH: Dp = 112.dp
internal val HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH: Dp = 48.dp

/**
 * Resolves the effective [OneHandedHudMode] for the active viewport.
 *
 * One-handed thumb-arc docking activates only on flat compact portrait phones
 * (`isCompactPhone && isPortrait && splitMode == SplitCockpitMode.NONE`) and is
 * automatically suspended on landscape phones, tablets, foldables in book/tabletop
 * posture, desktop floaters, or while 2D Layout Edit mode is active.
 */
internal fun resolveEffectiveOneHandedHudMode(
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
internal val HUD_PERF_OVERLAY_MAX_WIDTH: Dp = 360.dp
internal const val HUD_PERF_OVERLAY_MAX_HEIGHT_FRACTION: Float = 0.45f
internal val HUD_DOCKED_SIDE_DRAWER_WIDTH: Dp = 340.dp
internal val HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH: Dp = 560.dp
internal val HUD_DOCKED_SIDE_DRAWER_MARGIN: Dp = 12.dp
internal val HUD_TOP_BANNER_MIN_CLEAR_SPAN: Dp = 200.dp

/** Resolved 2D size budget for [WorldMinimapOverlay] given viewport width and open vertical gap. */
internal data class WorldMinimapBudget(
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
internal data class WorldMinimapChromeMetrics(
    val stackExpandedHeader: Boolean,
    val stackCollapsedHeader: Boolean,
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
internal fun computeScaledTouchTargetDp(
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    baseDp: Dp = HUD_MIN_TOUCH_TARGET,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    return (baseDp.value * clampedScale).dp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
}

/** Scales inter-item HUD cluster spacing smoothly while keeping gutters legible and non-overlapping. */
internal fun computeScaledHudSpacingDp(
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
internal fun computeJoystickDiameter(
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
internal fun computeDpadButtonSizeDp(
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
internal fun isTabletHudViewport(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
): Boolean = viewportWidthDp >= HUD_TABLET_MIN_WIDTH && viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT

/**
 * Returns true when the viewport qualifies for desktop HUD chrome (`>= 840.dp` wide and
 * `>= 480.dp` tall), enabling the non-modal floating [DesktopCameraHud] and desktop taskbar
 * toggle while keeping compact phone/tablet camera sheets unchanged below the desktop breakpoint.
 */
internal fun isDesktopHudViewport(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
): Boolean = viewportWidthDp >= HUD_DESKTOP_MIN_WIDTH && viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT

/**
 * Returns true when a short landscape viewport (`0 < viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT`)
 * has enough horizontal room to place the centered bottom chat bar inline between the left and right
 * bottom clusters with at least [horizontalGutter] (`8.dp`) clearance on both sides.
 */
internal fun canPlaceBottomClustersInlineWithChatBar(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    chatBarVisible: Boolean,
    chatBarWidthDp: Dp,
    leftClusterWidthDp: Dp,
    rightClusterWidthDp: Dp,
    startEdgePaddingDp: Dp,
    endEdgePaddingDp: Dp,
    horizontalGutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
): Boolean {
    if (!chatBarVisible) return false
    if (viewportHeightDp <= 0.dp || viewportHeightDp >= HUD_SHORT_VIEWPORT_MAX_HEIGHT) return false
    if (chatBarWidthDp <= 0.dp) return false
    val chatLeft = ((viewportWidthDp - chatBarWidthDp) * 0.5f).coerceAtLeast(0.dp)
    val chatRight = (chatLeft + chatBarWidthDp).coerceAtMost(viewportWidthDp)
    val leftClusterRight = startEdgePaddingDp + leftClusterWidthDp
    val rightClusterLeft = viewportWidthDp - endEdgePaddingDp - rightClusterWidthDp
    return (chatLeft - leftClusterRight) >= horizontalGutter &&
        (rightClusterLeft - chatRight) >= horizontalGutter
}

/**
 * Resolved hinge-safe top and bottom overlay pane metrics for World HUD slots, computed once from
 * [WindowPostureState] via [resolveHingeSafeOverlayPane] and [computeHingeSplitGeometry].
 *
 * When [isConstrained] is `false` (`FLAT` posture or unusable hinge geometry), both panes match
 * the full viewport verbatim so flat layout calculations are unchanged.
 */
internal data class WorldHudFoldableSafePaneMetrics(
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
internal fun resolveWorldHudFoldableSafePaneMetrics(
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
 * Computes the maximum width of the Bottom Chat Bar given viewport width, optional viewport height,
 * [scale], active horizontal edge insets, and optional foldable [safePaneWidthDp], ensuring it
 * stays within viewport and hinge-safe pane bounds, caps at
 * [HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH] (`360.dp`) on short landscape viewports (`< 480.dp` tall),
 * and reserves space for [DesktopCameraHudTaskbarToggle] plus [HUD_SLOT_HORIZONTAL_GUTTER] on
 * desktop HUD viewports (`>= 840.dp x 480.dp`).
 */
internal fun computeChatBarMaxWidthDp(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp = Dp.Unspecified,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    hasDesktopTaskbar: Boolean = false,
    safePaneWidthDp: Dp = Dp.Unspecified,
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    measuredTaskbarToggleWidthDp: Dp = Dp.Unspecified,
): Dp {
    val effectiveWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        minOf(viewportWidthDp, safePaneWidthDp)
    } else {
        viewportWidthDp
    }
    val isDesktopViewport = viewportHeightDp != Dp.Unspecified &&
        isDesktopHudViewport(
            viewportWidthDp = effectiveWidthDp,
            viewportHeightDp = viewportHeightDp,
        )
    val horizontalReservePerSide = if (isDesktopViewport && !hasDesktopTaskbar) {
        val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
            desktopCameraHudScale = desktopCameraHudScale,
        )
        val taskbarToggleReserveDp = if (
            measuredTaskbarToggleWidthDp != Dp.Unspecified &&
            measuredTaskbarToggleWidthDp > 0.dp
        ) {
            maxOf(desktopCameraHudFallback.taskbarToggleReservedWidthDp, measuredTaskbarToggleWidthDp)
        } else {
            desktopCameraHudFallback.taskbarToggleReservedWidthDp
        }
        HUD_BOTTOM_CLUSTER_EDGE_PADDING +
            extraHorizontalInsetDp +
            taskbarToggleReserveDp +
            HUD_SLOT_HORIZONTAL_GUTTER
    } else {
        8.dp + extraHorizontalInsetDp
    }
    val available = (effectiveWidthDp - horizontalReservePerSide * 2).coerceAtLeast(0.dp)
    val maxCap = if (
        viewportHeightDp != Dp.Unspecified &&
        viewportHeightDp > 0.dp &&
        viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    ) {
        HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH
    } else {
        HUD_CHAT_BAR_MAX_WIDTH
    }
    val base = minOf(available, maxCap)
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val minWidth = minOf(HUD_CHAT_BAR_MIN_WIDTH, available)
    return (base.value * clampedScale).dp.coerceIn(minWidth, available)
}

internal const val WORLD_CHAT_BAR_BASE_NON_COMPACT_BUTTON_COUNT: Int = 5
internal const val WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT: Int = 6
internal val WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING: Dp = 4.dp
internal val WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING: Dp = 4.dp
internal val WORLD_CHAT_BAR_ESTIMATED_CHANNEL_BADGE_BASE_WIDTH: Dp = 44.dp
internal val WORLD_CHAT_BAR_COMMAND_PROMPT_ESTIMATED_WIDTH: Dp = 16.dp
internal val WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH: Dp = 12.dp

/**
 * Returns the number of interactive buttons rendered directly in the non-compact single-row
 * [WorldChatBar] layout (5 base buttons: history, range, translate, roleplay, send; plus optional
 * voice dictation and sent-history recall triggers).
 */
internal fun computeNonCompactChatBarButtonCount(
    speechRecognitionAvailable: Boolean,
    showHistoryRecallTrigger: Boolean,
): Int = WORLD_CHAT_BAR_BASE_NON_COMPACT_BUTTON_COUNT +
    (if (speechRecognitionAvailable) 1 else 0) +
    (if (showHistoryRecallTrigger) 1 else 0)

/**
 * Computes the minimum container width required for the non-compact single-row [WorldChatBar]
 * layout to preserve at least [minInputWidth] (`160.dp`) for the text input after reserving
 * space for [buttonCount] scaled buttons, outer/input-row padding, inter-item spacing, and
 * inline input chrome (channel badge, optional command-prompt prefix, and retro input well).
 */
internal fun computeNonCompactChatBarMinWidthDp(
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
): Dp {
    val resolvedTarget = targetSize.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    val resolvedButtonCount = buttonCount.coerceAtLeast(1)
    val resolvedRangeWidth = rangeButtonWidth.coerceAtLeast(resolvedTarget)
    val resolvedOuterPadding = outerHorizontalPadding.coerceAtLeast(0.dp)
    val resolvedItemSpacing = itemSpacing.coerceAtLeast(0.dp)
    val resolvedInputRowPadding = inputRowHorizontalPadding.coerceAtLeast(0.dp)
    val resolvedInlineChrome = inlineChromeWidth.coerceAtLeast(0.dp)
    val resolvedMinInput = minInputWidth.coerceAtLeast(0.dp)

    val buttonsWidth = (resolvedTarget * (resolvedButtonCount - 1)) + resolvedRangeWidth
    val gapsWidth = resolvedItemSpacing * resolvedButtonCount
    return (resolvedOuterPadding * 2) +
        buttonsWidth +
        gapsWidth +
        (resolvedInputRowPadding * 2) +
        resolvedInlineChrome +
        resolvedMinInput
}

/**
 * Computes the remaining width available for the text input inside the non-compact single-row
 * [WorldChatBar] layout for a given [availableWidth].
 */
internal fun computeNonCompactChatBarRemainingInputWidthDp(
    availableWidth: Dp,
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
): Dp {
    val nonInputWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = buttonCount,
        rangeButtonWidth = rangeButtonWidth,
        outerHorizontalPadding = outerHorizontalPadding,
        itemSpacing = itemSpacing,
        inputRowHorizontalPadding = inputRowHorizontalPadding,
        inlineChromeWidth = inlineChromeWidth,
        minInputWidth = 0.dp,
    )
    return (availableWidth - nonInputWidth).coerceAtLeast(0.dp)
}

/**
 * Returns `true` when [availableWidth] is too narrow for the non-compact single-row [WorldChatBar]
 * layout to leave at least [minInputWidth] (`160.dp`) for text entry (or falls below the baseline
 * [HUD_COMPACT_CHAT_BAR_MAX_WIDTH] floor), requiring compact mode fallback.
 */
internal fun shouldUseCompactChatBarForWidthBudget(
    availableWidth: Dp,
    targetSize: Dp,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    rangeButtonWidth: Dp = targetSize,
    outerHorizontalPadding: Dp = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
    itemSpacing: Dp = LookResolver.densityTokensFor(DensityProfile.STANDARD).microSpacing,
    inputRowHorizontalPadding: Dp = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
    inlineChromeWidth: Dp = 0.dp,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
): Boolean {
    if (availableWidth <= 0.dp) return false
    val requiredMinWidth = maxOf(
        HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
        computeNonCompactChatBarMinWidthDp(
            targetSize = targetSize,
            buttonCount = buttonCount,
            rangeButtonWidth = rangeButtonWidth,
            outerHorizontalPadding = outerHorizontalPadding,
            itemSpacing = itemSpacing,
            inputRowHorizontalPadding = inputRowHorizontalPadding,
            inlineChromeWidth = inlineChromeWidth,
            minInputWidth = minInputWidth,
        ),
    )
    return availableWidth < requiredMinWidth
}

/**
 * Computes the scale-aware compact-mode width threshold for [WorldViewportAndOverlayHost] so
 * enlarging [chatBarScale] (up to `1.40x`) or increasing font scale/density never lets the
 * single-row non-compact layout crush the chat input below [minInputWidth] (`160.dp`).
 */
internal fun computeScaledChatBarCompactThresholdDp(
    chatBarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    isCommandPromptChrome: Boolean = false,
    hasRetroInputWell: Boolean = false,
    fontScale: Float = 1f,
    buttonCount: Int = WORLD_CHAT_BAR_DEFAULT_NON_COMPACT_BUTTON_COUNT,
    minInputWidth: Dp = COMPACT_CHAT_BAR_MIN_INPUT_WIDTH,
): Dp {
    val safeFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(0.5f) ?: 1f
    val targetSize = computeScaledTouchTargetDp(scale = chatBarScale)
    val channelBadgeChrome = (WORLD_CHAT_BAR_ESTIMATED_CHANNEL_BADGE_BASE_WIDTH.value * safeFontScale).dp +
        densityTokens.compactSpacing
    val commandPromptChrome = if (isCommandPromptChrome) {
        (WORLD_CHAT_BAR_COMMAND_PROMPT_ESTIMATED_WIDTH.value * safeFontScale).dp +
            densityTokens.compactSpacing
    } else {
        0.dp
    }
    val retroInputChrome = if (hasRetroInputWell) WORLD_CHAT_BAR_RETRO_INPUT_WELL_CHROME_WIDTH else 0.dp
    val fontScaleSafetyBump = if (safeFontScale > 1.25f) ((safeFontScale - 1f) * 60f).dp else 0.dp
    val budgetMinWidth = computeNonCompactChatBarMinWidthDp(
        targetSize = targetSize,
        buttonCount = buttonCount,
        outerHorizontalPadding = WORLD_CHAT_BAR_OUTER_HORIZONTAL_PADDING,
        itemSpacing = densityTokens.microSpacing,
        inputRowHorizontalPadding = WORLD_CHAT_BAR_INPUT_ROW_HORIZONTAL_PADDING,
        inlineChromeWidth = channelBadgeChrome + commandPromptChrome + retroInputChrome + fontScaleSafetyBump,
        minInputWidth = minInputWidth,
    )
    return maxOf(HUD_COMPACT_CHAT_BAR_MAX_WIDTH, budgetMinWidth)
}

/**
 * Computes the scaled width ceiling for performance and lag overlays so [perfOverlayScale]
 * values above `1.0x` (up to `1.40x`) are not discarded by the base [HUD_PERF_OVERLAY_MAX_WIDTH]
 * constant.
 */
internal fun computePerfOverlayMaxWidthCeiling(
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
    return (HUD_PERF_OVERLAY_MAX_WIDTH.value * clampedScale).dp
}

/**
 * Scales typography proportionally for 2D HUD overlays while respecting the clamped cluster scale
 * range (`0.75f..1.40f`) and optional pack [minMetadataDp] legibility floor.
 */
internal fun TextStyle.scaledForHudOverlay(
    scale: Float,
    minMetadataDp: Int = 0,
): TextStyle {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val scaleChanged = abs(clampedScale - HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE) >= 1e-3f
    val scaledFontSize = if (scaleChanged && fontSize.isSpecified) fontSize * clampedScale else fontSize
    val scaledLineHeight = if (scaleChanged && lineHeight.isSpecified) lineHeight * clampedScale else lineHeight
    val finalFontSize = clampMetadataFontSize(scaledFontSize, minMetadataDp)
    val finalLineHeight = clampMetadataLineHeight(scaledFontSize, scaledLineHeight, minMetadataDp)
    if (finalFontSize == fontSize && finalLineHeight == lineHeight) {
        return this
    }
    return copy(
        fontSize = finalFontSize,
        lineHeight = finalLineHeight,
    )
}

/**
 * Computes the available width inside Slot 1 (Top-Start) so overlays such as
 * [WorldPerformanceMonitorOverlay] respect [perfOverlayScale] while never colliding with
 * Slot 2 (Top-End) even when [McpHudKillSwitchChip] is visible on a 360dp phone.
 */
internal fun computeTopStartAvailableWidth(
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
    perfOverlayScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
): Dp {
    val viewportLimit = (viewportWidthDp - startPadding - topStartEndPadding)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val scaledCeiling = computePerfOverlayMaxWidthCeiling(perfOverlayScale)
        .coerceAtLeast(HUD_PERF_OVERLAY_MIN_WIDTH)
    val baseWidth = viewportLimit.coerceAtMost(HUD_PERF_OVERLAY_MAX_WIDTH)
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(perfOverlayScale)
    return (baseWidth.value * clampedScale).dp
        .coerceIn(HUD_PERF_OVERLAY_MIN_WIDTH, minOf(viewportLimit, scaledCeiling))
}

/**
 * Computes the maximum combined vertical height budget for performance and lag overlays, capping
 * at `45%` of [viewportHeightDp] or the remaining space above bottom HUD clusters while preserving
 * a safe [HUD_MIN_TOUCH_TARGET] floor.
 */
internal fun computePerfOverlayMaxHeightDp(
    viewportHeightDp: Dp,
    topOffsetDp: Dp,
    bottomClearanceDp: Dp,
    gutter: Dp = HUD_SLOT_VERTICAL_GUTTER,
): Dp {
    val viewportBudget = (viewportHeightDp.value * HUD_PERF_OVERLAY_MAX_HEIGHT_FRACTION).dp
    val remainingBudget = viewportHeightDp - topOffsetDp - bottomClearanceDp - gutter
    return minOf(viewportBudget, remainingBudget).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
}

/**
 * Returns true when Top Essentials is hidden and row-one horizontal space beside Top-End controls
 * (such as [WorldHudRestoreControls] + [WorldZenToggleButton]) is narrower than
 * [HUD_PERF_OVERLAY_MIN_WIDTH], requiring `PERF_LAG` to shift below row one.
 */
internal fun shouldOffsetPerfLagBelowTopEnd(
    showTopEssentialsBar: Boolean,
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
): Boolean {
    if (showTopEssentialsBar) return false
    val rowOneWidth = viewportWidthDp - startPadding - topStartEndPadding
    return rowOneWidth < HUD_PERF_OVERLAY_MIN_WIDTH
}

/**
 * Computes the vertical top offset for the `PERF_LAG` cluster. When [showTopEssentialsBar] is
 * false and row-one width is narrower than [HUD_PERF_OVERLAY_MIN_WIDTH], offsets `PERF_LAG` below
 * the measured Top-End controls (at least [HUD_MIN_TOP_BAR_HEIGHT] + [extraHudPadTop]) plus
 * [rowGap] so it never collides with [WorldHudRestoreControls].
 */
internal fun computePerfLagTopOffsetDp(
    showTopEssentialsBar: Boolean,
    measuredTopEssentialsHeightDp: Dp,
    measuredTopEndHeightDp: Dp,
    viewportWidthDp: Dp,
    topStartEndPadding: Dp,
    startPadding: Dp = 8.dp,
    extraHudPadTop: Dp = 0.dp,
    rowGap: Dp = 6.dp,
): Dp = when {
    showTopEssentialsBar -> {
        val topEssentialsBottomDp = if (measuredTopEssentialsHeightDp > 0.dp) {
            measuredTopEssentialsHeightDp
        } else {
            56.dp + extraHudPadTop
        }
        topEssentialsBottomDp + rowGap
    }

    shouldOffsetPerfLagBelowTopEnd(
        showTopEssentialsBar = false,
        viewportWidthDp = viewportWidthDp,
        topStartEndPadding = topStartEndPadding,
        startPadding = startPadding,
    ) -> {
        maxOf(measuredTopEndHeightDp, HUD_MIN_TOP_BAR_HEIGHT + extraHudPadTop) + rowGap
    }

    else -> 2.dp + extraHudPadTop + rowGap
}

/** Resolved horizontal width cap and trailing end padding for [WorldTopCenterBannerSlot]. */
internal data class TopBannerSlotLayout(
    val maxWidthDp: Dp,
    val endPaddingDp: Dp,
)

/**
 * Computes the horizontal clear-span layout (`maxWidthDp` and `endPaddingDp`) for the Top-Center
 * priority banner slot so it centers within the unoccluded horizontal span to the left of the
 * top-right minimap or trailing docked drawer on wide viewports (`>= 600.dp`).
 *
 * When a full-width expanded panel reduces the clear span below [HUD_TOP_BANNER_MIN_CLEAR_SPAN],
 * falls back to symmetric [edgeMargin] padding and [defaultMax] so safety-critical banners
 * (such as `MCP_APPROVAL` and `AUTOPILOT`) remain readable.
 */
internal fun computeTopBannerSlotLayout(
    viewportWidthDp: Dp,
    minimapVisible: Boolean,
    minimapWidthDp: Dp,
    edgeMargin: Dp = 12.dp,
    minimapEndPadding: Dp = 10.dp,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    trailingOcclusionWidthDp: Dp = 0.dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
): TopBannerSlotLayout {
    val effectiveWidthDp = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        minOf(viewportWidthDp, safePaneWidthDp)
    } else {
        viewportWidthDp
    }
    val defaultMax = (effectiveWidthDp - edgeMargin * 2).coerceIn(0.dp, 460.dp)
    val minimapOcclusion = if (minimapVisible && effectiveWidthDp >= HUD_COMPACT_PHONE_MAX_WIDTH) {
        minimapEndPadding + minimapWidthDp + gutter
    } else {
        0.dp
    }
    val effectiveTrailingOcclusion = maxOf(minimapOcclusion, trailingOcclusionWidthDp)
    if (effectiveTrailingOcclusion <= 0.dp || effectiveWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH) {
        return TopBannerSlotLayout(
            maxWidthDp = defaultMax,
            endPaddingDp = edgeMargin,
        )
    }
    val endPaddingDp = maxOf(edgeMargin, effectiveTrailingOcclusion)
    val clearSpanWidth = (effectiveWidthDp - edgeMargin - endPaddingDp).coerceAtLeast(0.dp)
    if (clearSpanWidth < HUD_TOP_BANNER_MIN_CLEAR_SPAN) {
        return TopBannerSlotLayout(
            maxWidthDp = defaultMax,
            endPaddingDp = edgeMargin,
        )
    }
    return TopBannerSlotLayout(
        maxWidthDp = minOf(defaultMax, clearSpanWidth),
        endPaddingDp = endPaddingDp,
    )
}

/**
 * Computes responsive chrome dimensions and header stacking flags for [WorldMinimapOverlay]
 * from [overlayWidthDp], [fontScale], [largeTypeEnabled], [densityTokens], and [isPanned].
 */
internal fun computeMinimapChromeMetrics(
    overlayWidthDp: Dp,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
    isPanned: Boolean = false,
): WorldMinimapChromeMetrics {
    val sanitizedFontScale = fontScale.takeIf { it.isFinite() }?.coerceAtLeast(1f) ?: 1f
    val baseLabelSmallLineHeightDp = if (largeTypeEnabled) {
        HUD_MINIMAP_LARGE_TYPE_LABEL_SMALL_LINE_HEIGHT_DP
    } else {
        HUD_MINIMAP_LABEL_SMALL_LINE_HEIGHT_DP
    }
    val labelSmallLineHeightDp = ceil(baseLabelSmallLineHeightDp * sanitizedFontScale).dp
    val outerVerticalPaddingDp = densityTokens.menuItemVerticalPadding * 2
    val gapDp = densityTokens.compactSpacing
    val headerStackGapDp = densityTokens.microSpacing

    val stackExpandedHeader = shouldStackMinimapHeader(
        containerWidthDp = overlayWidthDp,
        fontScale = sanitizedFontScale,
        buttonCount = 2,
        horizontalPaddingDp = outerVerticalPaddingDp,
        largeTypeEnabled = largeTypeEnabled,
    )
    val expandedHeaderHeightDp = if (stackExpandedHeader) {
        labelSmallLineHeightDp + headerStackGapDp + HUD_MIN_TOUCH_TARGET
    } else {
        maxOf(HUD_MIN_TOUCH_TARGET, labelSmallLineHeightDp)
    }

    val bottomChipHeightDp = maxOf(HUD_MIN_TOUCH_TARGET, labelSmallLineHeightDp + outerVerticalPaddingDp)
    val pannedRecenterHeightDp = if (isPanned) {
        bottomChipHeightDp + gapDp
    } else {
        0.dp
    }
    val expandedChromeWithoutHintDp = outerVerticalPaddingDp +
        expandedHeaderHeightDp +
        gapDp * 2 +
        pannedRecenterHeightDp +
        bottomChipHeightDp
    val hintLineHeightWithGapDp = gapDp + labelSmallLineHeightDp
    val expandedChromeWithHintDp = expandedChromeWithoutHintDp + hintLineHeightWithGapDp

    val stackCollapsedHeader = shouldStackMinimapHeader(
        containerWidthDp = overlayWidthDp,
        fontScale = sanitizedFontScale,
        buttonCount = 1,
        horizontalPaddingDp = HUD_MINIMAP_COLLAPSED_PILL_HORIZONTAL_PADDING,
        largeTypeEnabled = largeTypeEnabled,
    )
    val collapsedPillHeightDp = if (stackCollapsedHeader) {
        HUD_MINIMAP_COLLAPSED_PILL_VERTICAL_PADDING * 2 +
            labelSmallLineHeightDp +
            headerStackGapDp +
            HUD_MIN_TOUCH_TARGET
    } else {
        maxOf(HUD_MINIMAP_COLLAPSED_PILL_HEIGHT, labelSmallLineHeightDp)
    }

    return WorldMinimapChromeMetrics(
        stackExpandedHeader = stackExpandedHeader,
        stackCollapsedHeader = stackCollapsedHeader,
        expandedHeaderHeightDp = expandedHeaderHeightDp,
        expandedChromeWithoutHintDp = expandedChromeWithoutHintDp,
        hintLineHeightWithGapDp = hintLineHeightWithGapDp,
        expandedChromeWithHintDp = expandedChromeWithHintDp,
        collapsedPillHeightDp = collapsedPillHeightDp,
    )
}

/**
 * Computes the 2D minimap size budget from viewport width, open vertical gap between
 * the minimap top clearance and the bottom HUD cluster, the user's [scale] multiplier,
 * typography scale ([fontScale], [largeTypeEnabled]), and [densityTokens].
 *
 * Uses [computeMinimapChromeMetrics] so stacked expanded headers, density padding/gaps,
 * panned recenter chip height, optional bottom hint line, and stacked collapsed pills
 * match the rendered [WorldMinimapOverlay].
 *
 * When vertical space is constrained, drops the non-essential bottom hint line first
 * (`showHintLine = false`) before shrinking the canvas toward [HUD_MINIMAP_MIN_CANVAS]
 * or collapsing to a pill.
 */
internal fun computeMinimapBudget(
    viewportWidthDp: Dp,
    availableHeightDp: Dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    extraHorizontalInsetDp: Dp = 0.dp,
    isPanned: Boolean = false,
    fontScale: Float = 1f,
    largeTypeEnabled: Boolean = false,
    densityTokens: ResolvedDensityTokens = LookResolver.densityTokensFor(DensityProfile.STANDARD),
): WorldMinimapBudget {
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val isCompactMinimap = viewportWidthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH
    val baseWidth = if (isCompactMinimap) HUD_MINIMAP_COMPACT_WIDTH else HUD_MINIMAP_STANDARD_WIDTH
    val baseCanvas = if (isCompactMinimap) HUD_MINIMAP_COMPACT_CANVAS else HUD_MINIMAP_STANDARD_CANVAS
    val maxSafeWidth = minOf(
        (viewportWidthDp - (10.dp + extraHorizontalInsetDp) * 2).coerceAtLeast(HUD_MINIMAP_MIN_WIDTH),
        (viewportWidthDp * 0.68f).coerceAtLeast(HUD_MINIMAP_MIN_WIDTH),
    )
    val width = (baseWidth.value * clampedScale).dp.coerceIn(HUD_MINIMAP_MIN_WIDTH, maxSafeWidth)
    val targetCanvas = (baseCanvas.value * clampedScale).dp.coerceIn(
        HUD_MINIMAP_MIN_CANVAS,
        (width - densityTokens.menuItemVerticalPadding * 2).coerceAtLeast(HUD_MINIMAP_MIN_CANVAS),
    )
    val chrome = computeMinimapChromeMetrics(
        overlayWidthDp = width,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
        isPanned = isPanned,
    )
    if (availableHeightDp >= targetCanvas + chrome.expandedChromeWithHintDp) {
        return WorldMinimapBudget(
            widthDp = width,
            canvasSizeDp = targetCanvas,
            totalHeightDp = targetCanvas + chrome.expandedChromeWithHintDp,
            collapsedToPill = false,
            showHintLine = true,
        )
    }
    val minExpandedHeight = HUD_MINIMAP_MIN_CANVAS + chrome.expandedChromeWithoutHintDp
    if (availableHeightDp < minExpandedHeight) {
        return WorldMinimapBudget(
            widthDp = width,
            canvasSizeDp = 0.dp,
            totalHeightDp = chrome.collapsedPillHeightDp,
            collapsedToPill = true,
            showHintLine = false,
        )
    }
    val canvas = (availableHeightDp - chrome.expandedChromeWithoutHintDp).coerceIn(
        HUD_MINIMAP_MIN_CANVAS,
        targetCanvas,
    )
    return WorldMinimapBudget(
        widthDp = width,
        canvasSizeDp = canvas,
        totalHeightDp = canvas + chrome.expandedChromeWithoutHintDp,
        collapsedToPill = false,
        showHintLine = false,
    )
}

/**
 * Returns true when the top-start essentials bar must stay on a single horizontal scroll row
 * rather than wrapping into multiple rows.
 *
 * All non-tablet viewports (portrait and landscape phones), compact phones, scaled bars
 * (`topEssentialsScale > 1.0f`), narrow/short viewports, and enlarged font scales stay single-row
 * so the 3D viewport center is never squeezed by multi-row chip wrapping. Wide tablet viewports
 * (`isTabletViewport`) at default/compact scale remain eligible for `ThemedFlowActionRow`.
 */
internal fun shouldUseSingleRowTopEssentials(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    isTabletViewport: Boolean,
    isCompactPhone: Boolean = viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH,
    topEssentialsScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    effectiveFontScale: Float = 1f,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
): Boolean = !isTabletViewport ||
    isCompactPhone ||
    topEssentialsScale > HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE ||
    viewportWidthDp <= 360.dp ||
    viewportHeightDp < 520.dp ||
    effectiveFontScale >= 1.2f ||
    (!isTabletViewport && densityProfile == DensityProfile.COMFORTABLE)

/**
 * Models the exact width and height (in dp) of the top-start essentials bar
 * (`Voice`, `Quick`, `Tools` by default on phones) given the available horizontal width.
 */
internal fun computeTopStartBarSizeDp(
    availableWidthDp: Float,
    chipWidthsDp: List<Float>? = null,
    chipHeightDp: Float = 48f,
    spacingDp: Float = 6f,
    isTabletViewport: Boolean = false,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    singleRow: Boolean = !isTabletViewport,
): Pair<Float, Float> {
    val resolvedChipWidths = chipWidthsDp ?: estimateDefaultTopStartChipWidthsDp(
        isTabletViewport = isTabletViewport,
        densityProfile = densityProfile,
        fontScale = fontScale,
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
internal fun computeMovementToolbarSizeDp(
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
internal fun computeMovementPadFallbackSizeDp(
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
 * cluster matching [WorldHudSlotLayout.solveBottomSlots].
 */
internal fun computeActionClusterFallbackWidthDp(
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
 * cluster matching [WorldHudSlotLayout.solveBottomSlots].
 */
internal fun computeActionClusterFallbackHeightDp(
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
internal data class DesktopCameraHudPlacement(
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
    ): HudRect {
        val clampedPanelWidth = panelWidthDp.coerceAtMost(maxPanelWidthDp)
        val right = (viewportWidthDp - panelEndPaddingDp).coerceAtLeast(0.dp)
        val left = (right - clampedPanelWidth).coerceAtLeast(0.dp)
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
    ): HudRect {
        val right = (viewportWidthDp - taskbarEndPaddingDp).coerceAtLeast(0.dp)
        val left = (right - taskbarWidthDp).coerceAtLeast(0.dp)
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
internal fun computeDesktopCameraHudObstacleRects(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    placement: DesktopCameraHudPlacement,
    desktopCameraHudVisible: Boolean,
    panelWidthDp: Dp = DESKTOP_CAMERA_HUD_WIDTH,
    panelHeightDp: Dp = DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT,
    taskbarWidthDp: Dp = DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH,
    taskbarHeightDp: Dp = DESKTOP_TASKBAR_HEIGHT,
    hasDesktopTaskbar: Boolean = false,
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
                ),
            )
        }
    }
}

/**
 * Computes the axis-aligned [HudRect] of [WorldTopCenterBannerSlot] in viewport dp coordinates
 * from a resolved [TopBannerSlotLayout].
 */
internal fun computeTopBannerBounds(
    viewportWidthDp: Dp,
    hudTopClearance: Dp,
    topBannerLayout: TopBannerSlotLayout,
    measuredBannerHeight: Dp = 0.dp,
    edgeMargin: Dp = 12.dp,
    minBannerHeight: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
): HudRect {
    val bannerWidth = topBannerLayout.maxWidthDp.value
    val clearSpanEnd = (viewportWidthDp.value - topBannerLayout.endPaddingDp.value).coerceAtLeast(edgeMargin.value)
    val clearSpanWidth = (clearSpanEnd - edgeMargin.value).coerceAtLeast(0f)
    val bannerLeft = edgeMargin.value + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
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
internal fun computeDefaultMinimapBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    minimapTopClearance: Dp,
    minimapBudget: WorldMinimapBudget,
    extraHorizontalInsetDp: Dp = 0.dp,
    minimapEndPadding: Dp = 10.dp,
): HudRect {
    val right = (viewportWidthDp.value - (minimapEndPadding.value + extraHorizontalInsetDp.value))
        .coerceAtLeast(minimapBudget.widthDp.value)
        .coerceAtMost(viewportWidthDp.value)
    val left = (right - minimapBudget.widthDp.value).coerceAtLeast(0f)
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
internal fun computeDesktopCameraHudPlacement(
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
): DesktopCameraHudPlacement {
    val startEdgePadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHorizontalInsetDp
    val endOffset = maxOf(startEdgePadding, trailingDrawerClearance)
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
            val minimapClearBudget = (
                minimapBounds.left.dp - startEdgePadding - horizontalGutter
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
        val right = (viewportWidthDp - endPadding).coerceAtLeast(0.dp)
        val left = (right - effectivePanelWidthDp).coerceAtLeast(0.dp)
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
                    val endToClearMinimap = (viewportWidthDp.value - minimapBounds.left + horizontalGutter.value).dp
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
internal fun computeHudTopClearance(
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
internal fun computeHudBottomClearance(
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
internal fun computeHudTopStartEndPadding(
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
internal fun computeHopItineraryTopClearance(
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
internal fun computeHopItineraryPillMaxWidth(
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
internal fun computeMinimapTopClearance(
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
internal fun computeMeasuredBottomHudHeight(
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
 * Computes the protected top-end HUD bounds (Zen toggle / notification bell / MCP kill switch)
 * used by 2D HUD cluster drag-and-drop collision avoidance.
 */
internal fun computeProtectedTopEndBounds(
    viewportWidthDp: Dp,
    measuredTopEndWidthDp: Dp,
    measuredTopEndHeightDp: Dp,
    extraHorizontalPadding: Dp,
    extraTopPadding: Dp,
): HudRect {
    val topEndWidthDp = measuredTopEndWidthDp.value.coerceAtLeast(HUD_MIN_TOP_END_WIDTH.value)
    val topEndHeightDp = measuredTopEndHeightDp.value.coerceAtLeast(48f)
    val topEndMargin = 8f + extraHorizontalPadding.value
    val topEndTop = 8f + extraTopPadding.value
    return HudRect(
        left = (viewportWidthDp.value - topEndMargin - topEndWidthDp).coerceAtLeast(0f),
        top = topEndTop,
        right = viewportWidthDp.value - topEndMargin,
        bottom = topEndTop + topEndHeightDp,
    )
}

/** Combined minimap clearance, budget, and top-center banner layout computed by [WorldHudCoordinator]. */
internal data class WorldMinimapAndBannerClearance(
    val minimapTopClearance: Dp,
    val bottomReservedForMinimap: Dp,
    val minimapBudget: WorldMinimapBudget,
    val topBannerLayout: TopBannerSlotLayout,
)

/**
 * Computes minimap top/bottom clearances, 2D minimap size budget, and top-center priority banner
 * clear-span layout in one pure-Kotlin pass so [WorldScreen] does not duplicate clearance math.
 */
internal fun computeMinimapAndBannerClearance(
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
        isTabletViewport = classifyLinkpointWindowClass(
            widthDp = viewportWidthDp.value,
            heightDp = viewportMaxHeightDp.value,
        ).useTabletHud,
    )
    val fallbackRightBottomHeight = if (camFlyOnTrailingEdge) {
        48.dp
    } else {
        fallbackMovementPadHeight
    }
    val trailingClusterHeight = if (effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB) {
        maxOf(measuredMovementPadHeight, fallbackMovementPadHeight) +
            maxOf(measuredActionClusterHeight, 48.dp) +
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
    )
    val topBannerLayout = computeTopBannerSlotLayout(
        viewportWidthDp = viewportWidthDp,
        minimapVisible = !zenMode && minimapVisible && !anyBottomSheetExpanded,
        minimapWidthDp = minimapBudget.widthDp,
        trailingOcclusionWidthDp = trailingDrawerClearance,
        safePaneWidthDp = topSafePaneWidthDp,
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
internal fun shouldShowOneHandedUtilityRail(
    isOneHandedActive: Boolean,
    imeVisible: Boolean,
): Boolean = isOneHandedActive && !imeVisible

/**
 * Shared render/layout specification for `world_one_handed_utility_rail` so
 * [WorldHudTopOverlay] and [WorldHudSlotLayout.solveOneHandedSlots] always model and render
 * the exact same vertical item count.
 */
internal data class OneHandedUtilityRailSpec(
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
internal fun resolveOneHandedUtilityRailSpec(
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
internal fun computeOneHandedUtilityRailItemCount(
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
internal fun hasActiveOneHandedDemotedTool(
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
internal fun computeOneHandedThumbDockBannerBottomPadding(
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
internal fun isBottomClusterInBottomRow(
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
internal fun isBottomClusterInBottomEndCorner(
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
internal fun computeBottomCenterBandBottomPadding(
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
internal fun resolveDockedBottomCenterBandBottomPadding(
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
    val isTabletViewport = if (viewportHeightDp != Dp.Unspecified) {
        isTabletHudViewport(viewportWidthDp = viewportWidthDp, viewportHeightDp = viewportHeightDp)
    } else {
        viewportWidthDp >= HUD_TABLET_MIN_WIDTH
    }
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
 * Pure live-content visibility predicate for [HudMacroStripOverlay], aligning its suppression
 * guards with bottom HUD controls (`!imeVisible`, `!effectiveOneHandedMode.isActive`).
 *
 * Edit-mode placeholder mounting is handled separately by [shouldShowHudMacroStripPlaceholder] so
 * toggling [hudMacroStripVisible] off or having no saved macros still mounts the `MACRO_STRIP`
 * placeholder during `hud2dEditLayoutMode`.
 */
@Suppress("UNUSED_PARAMETER")
internal fun shouldShowHudMacroStrip(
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
): Boolean = !zenMode &&
    !showArPassthroughHud &&
    !anyOverlayOpen &&
    !hudLoupeActive &&
    !imeVisible &&
    !effectiveOneHandedMode.isActive &&
    !hasSelectedPick &&
    !dockedBottomSheetActive &&
    hudMacroStripVisible &&
    (hasMacros || recordModeEnabled)

/**
 * Pure predicate for mounting [Hud2dClusterPlaceholder] for `MACRO_STRIP` during 2D HUD layout
 * editing when live [HudMacroStripOverlay] content is hidden.
 */
internal fun shouldShowHudMacroStripPlaceholder(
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
 * [HUD_MACRO_STRIP_MAX_WIDTH] x [HUD_MACRO_STRIP_FALLBACK_HEIGHT].
 */
internal fun computeHudMacroStripBounds(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    bottomPaddingDp: Dp,
    extraHudPadH: Dp = 0.dp,
    trailingDrawerClearance: Dp = 0.dp,
    measuredWidthDp: Dp = Dp.Unspecified,
    measuredHeightDp: Dp = Dp.Unspecified,
): HudRect {
    val safeW = viewportWidthDp.coerceAtLeast(0.dp)
    val safeH = viewportHeightDp.coerceAtLeast(0.dp)
    val startPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH.coerceAtLeast(0.dp)
    val endPadding = maxOf(startPadding, trailingDrawerClearance.coerceAtLeast(0.dp))
    val availableWidth = (safeW - startPadding - endPadding).coerceAtLeast(0.dp)
    val rawWidth = if (measuredWidthDp != Dp.Unspecified && measuredWidthDp > 0.dp) {
        measuredWidthDp
    } else {
        HUD_MACRO_STRIP_MAX_WIDTH
    }
    val effectiveWidth = minOf(rawWidth, availableWidth)
    val effectiveHeight = if (measuredHeightDp != Dp.Unspecified && measuredHeightDp > 0.dp) {
        measuredHeightDp
    } else {
        HUD_MACRO_STRIP_FALLBACK_HEIGHT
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
internal data class WorldHudOverlayState(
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

    val hasBackDismissibleOverlay: Boolean
        get() = diagnosticPickMode ||
            hud2dEditLayoutMode ||
            hudEditLayoutMode ||
            showHoverPopover ||
            hudMenuOpen ||
            camControlsExpanded ||
            hasSelectedPick ||
            activeTool != ActiveWorldTool.NONE ||
            chatMiniFeedExpanded

    fun openTool(tool: ActiveWorldTool): WorldHudOverlayState = if (tool == ActiveWorldTool.NONE) {
        copy(activeTool = ActiveWorldTool.NONE)
    } else {
        copy(
            activeTool = tool,
            hasSelectedPick = false,
            camControlsExpanded = false,
            showHoverPopover = false,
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
        chatMiniFeedExpanded = false,
    )

    fun dismissPick(): WorldHudOverlayState = copy(hasSelectedPick = false)

    fun setCameraControlsExpanded(expanded: Boolean): WorldHudOverlayState = if (expanded) {
        copy(
            camControlsExpanded = true,
            activeTool = ActiveWorldTool.NONE,
            hasSelectedPick = false,
            chatMiniFeedExpanded = false,
        )
    } else {
        copy(
            camControlsExpanded = false,
            showHoverPopover = false,
        )
    }

    fun setHoverPopoverVisible(visible: Boolean): WorldHudOverlayState = copy(showHoverPopover = visible)

    fun setChatMiniFeedExpanded(expanded: Boolean): WorldHudOverlayState = if (expanded) {
        copy(
            chatMiniFeedExpanded = true,
            activeTool = ActiveWorldTool.NONE,
            hasSelectedPick = false,
            camControlsExpanded = false,
            showHoverPopover = false,
        )
    } else {
        copy(chatMiniFeedExpanded = false)
    }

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

    fun dismissTopOverlayOnBack(): WorldHudOverlayState = when {
        diagnosticPickMode -> copy(diagnosticPickMode = false)
        hud2dEditLayoutMode -> copy(hud2dEditLayoutMode = false)
        hudEditLayoutMode -> copy(hudEditLayoutMode = false)
        showHoverPopover -> copy(showHoverPopover = false)
        hudMenuOpen -> copy(hudMenuOpen = false)
        camControlsExpanded -> copy(camControlsExpanded = false)
        hasSelectedPick -> copy(hasSelectedPick = false)
        activeTool != ActiveWorldTool.NONE -> copy(activeTool = ActiveWorldTool.NONE)
        chatMiniFeedExpanded -> copy(chatMiniFeedExpanded = false)
        else -> this
    }

    fun resetForZenMode(): WorldHudOverlayState = WorldHudOverlayState()
}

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
    CROWD_DIET,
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
        crowdDietActive: Boolean = false,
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
        crowdDietActive -> TopCenterBannerKind.CROWD_DIET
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

/** Axis-aligned bounding box in dp coordinates used by the pure JVM HUD geometry solver. */
data class HudRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun overlaps(other: HudRect): Boolean = left < other.right && right > other.left && top < other.bottom && bottom > other.top

    fun verticalGapTo(below: HudRect): Float = below.top - bottom

    fun horizontalGapTo(rightward: HudRect): Float = rightward.left - right
}

/** Resolved top-region HUD slot bounding boxes for collision verification. */
data class WorldHudTopLayoutGeometry(
    val topStartBounds: HudRect?,
    val topEndBounds: HudRect,
    val bannerBounds: HudRect?,
    val minimapBounds: HudRect?,
    val minimapCollapsedToPill: Boolean = false,
    val topStartContentWidthDp: Float = topStartBounds?.width ?: 0f,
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

/** Resolved one-handed thumb-arc HUD geometry for JVM collision and reachability verification. */
data class WorldHudOneHandedLayoutGeometry(
    val effectiveMode: OneHandedHudMode,
    val movementPadBounds: HudRect,
    val actionClusterBounds: HudRect,
    val utilityRailBounds: HudRect,
    val bannerBounds: HudRect?,
    val chatBarBounds: HudRect?,
    val outerStackWidthDp: Float,
    val thumbDockTopY: Float,
    val maxUtilityRailHeightDp: Float = utilityRailBounds.height,
)

/** Resolved bottom-corner alignments for the movement pad and Cam/Fly cluster. */
data class WorldHudBottomSlots(
    val movementPadAlignment: Alignment,
    val movementPadHorizontalAlignment: Alignment.Horizontal,
    val camFlyAlignment: Alignment,
    val camFlyHorizontalAlignment: Alignment.Horizontal,
    val autoHideWhenIdle: Boolean,
    val oneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    val physicalMovementPadAlignment: Alignment = movementPadAlignment,
    val physicalMovementPadHorizontalAlignment: Alignment.Horizontal = movementPadHorizontalAlignment,
    val physicalCamFlyAlignment: Alignment = camFlyAlignment,
    val physicalCamFlyHorizontalAlignment: Alignment.Horizontal = camFlyHorizontalAlignment,
) {
    val isOneHandedActive: Boolean
        get() = oneHandedMode.isActive
}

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
     * and top-end minimap).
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

        val bannerBounds = if (bannerActive) {
            val bannerEdgeMargin = 12f
            val bannerLayout = computeTopBannerSlotLayout(
                viewportWidthDp = viewportWidthDp.dp,
                minimapVisible = minimapVisible && !zenMode,
                minimapWidthDp = minimapBudgetPreview.widthDp,
                minimapEndPadding = (10f + extraH).dp,
                edgeMargin = bannerEdgeMargin.dp,
                trailingOcclusionWidthDp = trailingOcclusionWidthDp.dp,
            )
            val bannerWidth = bannerLayout.maxWidthDp.value
            val clearSpanEnd = (viewportWidthDp - bannerLayout.endPaddingDp.value).coerceAtLeast(bannerEdgeMargin)
            val clearSpanWidth = (clearSpanEnd - bannerEdgeMargin).coerceAtLeast(0f)
            val bannerLeft = bannerEdgeMargin + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
            HudRect(
                left = bannerLeft,
                top = hudTopClearance,
                right = bannerLeft + bannerWidth,
                bottom = hudTopClearance + bannerHeightDp.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value),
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
            ).value
            val bottomReserved = bottomReservedHeightDp ?: run {
                val bottom = solveBottomSlots(
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    layoutSettings = normalizedLayout,
                )
                val rightBottomTop = minOf(bottom.movementPadBounds.top, bottom.actionClusterBounds.top)
                (viewportHeightDp - rightBottomTop).coerceAtLeast(0f)
            }
            val availableMinimapHeight = (viewportHeightDp - bottomReserved - HUD_SLOT_VERTICAL_GUTTER.value - minimapTop)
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

    /**
     * Computes actual default HUD chrome coverage ratio from real slot geometry produced by
     * [solveTopSlots], [solveBottomSlots], and [computeMovementToolbarSizeDp], including desktop
     * camera HUD and taskbar toggle chrome on qualifying desktop viewports (`>= 840.dp x 480.dp`).
     */
    fun defaultChromeCoverageFraction(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        joystickDiameterDp: Float? = null,
        desktopCameraHudVisible: Boolean = true,
        hasDesktopTaskbar: Boolean = false,
        inlineCamGfxOverlayVisible: Boolean = false,
        densityProfile: DensityProfile = DensityProfile.STANDARD,
        fontScale: Float = 1f,
        desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    ): Float {
        if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 1f
        val viewportArea = viewportWidthDp * viewportHeightDp
        val top = solveTopSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            densityProfile = densityProfile,
            fontScale = fontScale,
        )
        val bottom = solveBottomSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            layoutSettings = HudOverlayLayoutSettings(
                desktopCameraHudScale = desktopCameraHudScale,
            ),
            hasDesktopTaskbar = hasDesktopTaskbar,
        )
        val topStartArea = top.topStartBounds?.let { top.topStartContentWidthDp * it.height } ?: 0f
        val topEndArea = top.topEndBounds.width * top.topEndBounds.height
        val resolvedJoystickDiameter = joystickDiameterDp ?: bottom.joystickDiameterDp
        val joystickRadius = resolvedJoystickDiameter * 0.5f
        val joystickArea = (PI * joystickRadius * joystickRadius).toFloat()
        val (toolbarWidth, toolbarHeight) = computeMovementToolbarSizeDp(
            isNarrowToolbar = bottom.compactActionRows,
            useDpad = false,
            autoHideWhenIdle = false,
            isTabletViewport = classifyLinkpointWindowClass(
                widthDp = viewportWidthDp,
                heightDp = viewportHeightDp,
            ).useTabletHud,
        )
        val toolbarArea = toolbarWidth * toolbarHeight
        val actionClusterArea = bottom.actionClusterBounds.width * bottom.actionClusterBounds.height
        val chatBarArea = bottom.chatBarBounds?.let { it.width * it.height } ?: 0f
        val desktopChromeArea = if (isDesktopHudViewport(viewportWidthDp.dp, viewportHeightDp.dp)) {
            val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
                desktopCameraHudScale = desktopCameraHudScale,
            )
            val toggleArea = if (hasDesktopTaskbar) {
                0f
            } else {
                desktopCameraHudFallback.taskbarToggleWidthDp.value * desktopCameraHudFallback.taskbarToggleHeightDp.value
            }
            val panelArea = if (desktopCameraHudVisible) {
                desktopCameraHudFallback.panelWidthDp.value * desktopCameraHudFallback.panelHeightDp.value
            } else {
                0f
            }
            toggleArea + panelArea
        } else {
            0f
        }
        val inlineCamGfxArea = if (inlineCamGfxOverlayVisible) {
            val maxStripWidth = minOf(
                WORLD_INLINE_STRIP_MAX_WIDTH.value,
                (viewportWidthDp - 24f).coerceAtLeast(0f),
            )
            val pillArea = minOf(WORLD_INLINE_CAM_PILL_WIDTH_DP, maxStripWidth) * WORLD_INLINE_CAM_PILL_HEIGHT_DP
            val rowArea = minOf(WORLD_INLINE_CAM_ROW_WIDTH_DP, maxStripWidth) * WORLD_INLINE_CAM_ROW_HEIGHT_DP
            pillArea + rowArea
        } else {
            0f
        }
        val totalChromeArea = topStartArea +
            topEndArea +
            joystickArea +
            toolbarArea +
            actionClusterArea +
            chatBarArea +
            desktopChromeArea +
            inlineCamGfxArea
        return (totalChromeArea / viewportArea).coerceIn(0f, 1f)
    }

    /**
     * Computes the unobstructed full-width vertical center fraction between the bottom edge of the
     * top HUD bar and the highest edge of the bottom HUD clusters (including the opt-in inline
     * CAM/GFX overlay when [inlineCamGfxOverlayVisible] is `true`).
     */
    fun openVerticalCenterFraction(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        inlineCamGfxOverlayVisible: Boolean = false,
    ): Float {
        if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 0f
        val top = solveTopSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
        )
        val bottom = solveBottomSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
        )
        val topBottomEdge = maxOf(top.topStartBounds?.bottom ?: 0f, top.topEndBounds.bottom)
        var bottomTopEdge = minOf(bottom.movementPadBounds.top, bottom.actionClusterBounds.top)
        if (inlineCamGfxOverlayVisible) {
            val stackedBottomClearance = bottom.chatBarBounds?.let {
                (viewportHeightDp - it.top + HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(0f)
            } ?: HUD_HIDDEN_BOTTOM_CLEARANCE.value
            val inlineBottomPadding = computeBottomCenterBandBottomPadding(
                hudBottomClearance = stackedBottomClearance.dp,
                measuredMovementPadHeight = bottom.movementPadBounds.height.dp,
                measuredActionClusterHeight = bottom.actionClusterBounds.height.dp,
                isCompactPhone = classifyLinkpointWindowClass(
                    widthDp = viewportWidthDp,
                    heightDp = viewportHeightDp,
                ).isCompactPhone,
                bottomClustersVisible = true,
                viewportWidthDp = viewportWidthDp.dp,
                measuredMovementPadWidth = bottom.movementPadBounds.width.dp,
                measuredActionClusterWidth = bottom.actionClusterBounds.width.dp,
                centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH,
            ).value
            val inlineTopEdge = (viewportHeightDp - inlineBottomPadding - WORLD_INLINE_CAM_HEIGHT.value)
                .coerceAtLeast(0f)
            bottomTopEdge = minOf(bottomTopEdge, inlineTopEdge)
        }
        return ((bottomTopEdge - topBottomEdge).coerceAtLeast(0f) / viewportHeightDp).coerceIn(0f, 1f)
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
    internal fun computeDefaultClusterBounds(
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
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val padH = extraHudPadHDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val padTop = extraHudPadTopDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val topEssentialsInsets = resolveTopEssentialsContainerInsets(
            densityTokens = LookResolver.densityTokensFor(densityProfile),
            extraHudPadH = padH.dp,
            extraHudPadTop = padTop.dp,
        )
        val padBottom = extraHudPadBottomDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val trailingClearance = trailingDrawerClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safeTopStartEndPad = topStartEndPaddingDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safePerfLagTop = perfLagTopOffsetDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safePerfLagEnd = perfLagEndPaddingDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safeMinimapTop = minimapTopClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val safeBottomClearance = hudBottomClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val slots = resolve(thumbstickPlacement)

        fun alignedRect(
            startPad: Float,
            topPad: Float,
            endPad: Float,
            bottomPad: Float,
            horizontalMode: Int, // 0 = Start, 1 = Center, 2 = End
            alignBottom: Boolean,
        ): HudRect {
            val availW = (safeW - startPad - endPad).coerceAtLeast(0f)
            val availH = (safeH - topPad - bottomPad).coerceAtLeast(0f)
            val effectiveW = clusterWidthDp.takeIf { it.isFinite() }?.coerceIn(0f, availW) ?: 0f
            val effectiveH = clusterHeightDp.takeIf { it.isFinite() }?.coerceIn(0f, availH) ?: 0f
            val left = when (horizontalMode) {
                2 -> ((safeW - endPad).coerceAtLeast(startPad) - effectiveW).coerceAtLeast(startPad)
                1 -> startPad + ((availW - effectiveW) * 0.5f)
                else -> startPad.coerceAtMost(safeW)
            }
            val top = if (alignBottom) {
                ((safeH - bottomPad).coerceAtLeast(topPad) - effectiveH).coerceAtLeast(topPad)
            } else {
                topPad.coerceAtMost(safeH)
            }
            return HudRect(
                left = left,
                top = top,
                right = (left + effectiveW).coerceAtMost(safeW),
                bottom = (top + effectiveH).coerceAtMost(safeH),
            )
        }

        return when (clusterId) {
            Hud2dClusterId.TOP_ESSENTIALS -> alignedRect(
                startPad = topEssentialsInsets.startPadding.value,
                topPad = topEssentialsInsets.topPadding.value,
                endPad = safeTopStartEndPad,
                bottomPad = 0f,
                horizontalMode = 0,
                alignBottom = false,
            )

            Hud2dClusterId.PERF_LAG -> alignedRect(
                startPad = 8f + padH,
                topPad = safePerfLagTop,
                endPad = safePerfLagEnd,
                bottomPad = 0f,
                horizontalMode = 0,
                alignBottom = false,
            )

            Hud2dClusterId.MINIMAP -> alignedRect(
                startPad = 0f,
                topPad = safeMinimapTop,
                endPad = 10f + padH,
                bottomPad = 0f,
                horizontalMode = 2,
                alignBottom = false,
            )

            Hud2dClusterId.MOVEMENT_PAD -> {
                val isEnd = slots.movementPadHorizontalAlignment == Alignment.End
                alignedRect(
                    startPad = 12f + padH,
                    topPad = 12f,
                    endPad = if (isEnd) maxOf(12f + padH, trailingClearance) else 12f + padH,
                    bottomPad = safeBottomClearance,
                    horizontalMode = if (isEnd) 2 else 0,
                    alignBottom = true,
                )
            }

            Hud2dClusterId.ACTION_CLUSTER -> {
                val isEnd = slots.camFlyHorizontalAlignment == Alignment.End
                alignedRect(
                    startPad = 12f + padH,
                    topPad = 12f,
                    endPad = if (isEnd) maxOf(12f + padH, trailingClearance) else 12f + padH,
                    bottomPad = safeBottomClearance,
                    horizontalMode = if (isEnd) 2 else 0,
                    alignBottom = true,
                )
            }

            Hud2dClusterId.CHAT_BAR -> alignedRect(
                startPad = 8f + padH,
                topPad = 6f,
                endPad = 8f + padH,
                bottomPad = 6f + padBottom,
                horizontalMode = 1,
                alignBottom = true,
            )

            Hud2dClusterId.DESKTOP_CAMERA_HUD -> alignedRect(
                startPad = 12f + padH,
                topPad = safeMinimapTop,
                endPad = maxOf(12f + padH, trailingClearance),
                bottomPad = safeBottomClearance + HUD_SLOT_VERTICAL_GUTTER.value,
                horizontalMode = 2,
                alignBottom = true,
            )

            Hud2dClusterId.MACRO_STRIP -> alignedRect(
                startPad = 12f + padH,
                topPad = safeMinimapTop,
                endPad = maxOf(12f + padH, trailingClearance),
                bottomPad = safeBottomClearance + HUD_SLOT_VERTICAL_GUTTER.value,
                horizontalMode = 1,
                alignBottom = true,
            )

            Hud2dClusterId.VOICE_CAPTIONS -> alignedRect(
                startPad = 8f + padH,
                topPad = safeMinimapTop,
                endPad = maxOf(8f + padH, trailingClearance),
                bottomPad = safeBottomClearance + HUD_SLOT_VERTICAL_GUTTER.value,
                horizontalMode = 1,
                alignBottom = true,
            )

            Hud2dClusterId.HOP_ITINERARY -> {
                val safeHudTop = hudTopClearanceDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: safeMinimapTop
                val safeBannerHeight = measuredBannerHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
                val hopTopPad = computeHopItineraryTopClearance(
                    hudTopClearance = safeHudTop.dp,
                    bannerActive = activeTopBanner,
                    measuredBannerHeight = safeBannerHeight.dp,
                ).value
                val startPad = HUD_BOTTOM_CLUSTER_EDGE_PADDING.value + padH
                val bannerEndPad = topBannerLayout?.endPaddingDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
                val endPad = maxOf(startPad, bannerEndPad, trailingClearance)
                val availW = (safeW - startPad - endPad).coerceAtLeast(0f)
                val availH = (safeH - hopTopPad - safeBottomClearance).coerceAtLeast(0f)
                val maxBannerW = topBannerLayout?.maxWidthDp?.value?.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: availW
                val effectiveW = clusterWidthDp.takeIf { it.isFinite() }?.coerceIn(0f, minOf(availW, maxBannerW)) ?: 0f
                val effectiveH = clusterHeightDp.takeIf { it.isFinite() }?.coerceIn(0f, availH) ?: 0f
                val left = startPad + ((availW - effectiveW) * 0.5f)
                val top = hopTopPad.coerceAtMost(safeH)
                HudRect(
                    left = left,
                    top = top,
                    right = (left + effectiveW).coerceAtMost(safeW),
                    bottom = (top + effectiveH).coerceAtMost(safeH),
                )
            }
        }
    }

    /**
     * Computes the viewport bounds of an active Top-Center banner slot (`WorldTopCenterBannerSlot`),
     * using [HUD_MIN_TOP_BANNER_HEIGHT] as a minimum height floor before the first measurement.
     */
    internal fun computeTopBannerBounds(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        hudTopClearanceDp: Float,
        topBannerLayout: TopBannerSlotLayout,
        measuredBannerHeightDp: Float = 0f,
        edgeMarginDp: Float = 12f,
    ): HudRect {
        val safeW = viewportWidthDp.coerceAtLeast(1f)
        val safeH = viewportHeightDp.coerceAtLeast(1f)
        val clearSpanEnd = (safeW - topBannerLayout.endPaddingDp.value).coerceAtLeast(edgeMarginDp)
        val clearSpanWidth = (clearSpanEnd - edgeMarginDp).coerceAtLeast(0f)
        val bannerWidth = topBannerLayout.maxWidthDp.value.coerceIn(0f, clearSpanWidth)
        val bannerLeft = edgeMarginDp + ((clearSpanWidth - bannerWidth).coerceAtLeast(0f) * 0.5f)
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
    internal fun resolveTopBannerFixedObstacle(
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
     * Combined output of solving active 2D HUD cluster placements and snapshotting the matching
     * [Hud2dDragPreviewContext] for zero-allocation drag preview queries.
     */
    data class Hud2dActiveLayoutSolution(
        val placements: Map<Hud2dClusterId, Hud2dResolvedClusterPlacement>,
        val previewContext: Hud2dDragPreviewContext?,
    )

    private inline fun findNearestOpenGridRect(
        targetLeft: Float,
        targetTop: Float,
        effectiveW: Float,
        effectiveH: Float,
        safeArea: HudRect,
        maxLeft: Float,
        maxTop: Float,
        protectedTopEndBounds: HudRect?,
        isBlocked: (HudRect) -> Boolean,
    ): HudRect? {
        val cols = HudOverlayLayoutSettings.DEFAULT_GRID_COLUMNS
        val rows = HudOverlayLayoutSettings.DEFAULT_GRID_ROWS
        val travelX = (maxLeft - safeArea.left).coerceAtLeast(0f)
        val travelY = (maxTop - safeArea.top).coerceAtLeast(0f)
        var bestFallback: HudRect? = null
        var bestDistanceSq = Float.POSITIVE_INFINITY
        for (row in 0..rows) {
            val candidateTop = (safeArea.top + (row.toFloat() / rows.toFloat()) * travelY)
                .coerceIn(safeArea.top, maxTop)
            for (col in 0..cols) {
                val candidateLeft = (safeArea.left + (col.toFloat() / cols.toFloat()) * travelX)
                    .coerceIn(safeArea.left, maxLeft)
                val candidate = HudRect(
                    left = candidateLeft,
                    top = candidateTop,
                    right = candidateLeft + effectiveW,
                    bottom = candidateTop + effectiveH,
                )
                if (
                    (protectedTopEndBounds == null || !candidate.overlaps(protectedTopEndBounds)) &&
                    !isBlocked(candidate)
                ) {
                    val dx = candidateLeft - targetLeft
                    val dy = candidateTop - targetTop
                    val distSq = dx * dx + dy * dy
                    if (distSq < bestDistanceSq) {
                        bestDistanceSq = distSq
                        bestFallback = candidate
                    }
                }
            }
        }
        return bestFallback
    }

    private inline fun trySingleAxisShift(
        rect: HudRect,
        existing: HudRect,
        effectiveW: Float,
        effectiveH: Float,
        safeArea: HudRect,
        maxLeft: Float,
        maxTop: Float,
        protectedTopEndBounds: HudRect?,
        gutterDp: Float,
        isBlocked: (HudRect) -> Boolean,
    ): HudRect? {
        for (index in 0..3) {
            val candidate = when (index) {
                0 -> HudRect(rect.left, existing.bottom + gutterDp, rect.left + effectiveW, existing.bottom + gutterDp + effectiveH)
                1 -> HudRect(rect.left, existing.top - gutterDp - effectiveH, rect.left + effectiveW, existing.top - gutterDp)
                2 -> HudRect(existing.right + gutterDp, rect.top, existing.right + gutterDp + effectiveW, rect.top + effectiveH)
                else -> HudRect(existing.left - gutterDp - effectiveW, rect.top, existing.left - gutterDp, rect.top + effectiveH)
            }
            if (
                candidate.left >= safeArea.left - 0.5f &&
                candidate.right <= safeArea.right + 0.5f &&
                candidate.top >= safeArea.top - 0.5f &&
                candidate.bottom <= safeArea.bottom + 0.5f &&
                (protectedTopEndBounds == null || !candidate.overlaps(protectedTopEndBounds)) &&
                !isBlocked(candidate)
            ) {
                val clampedLeft = candidate.left.coerceIn(safeArea.left, maxLeft)
                val clampedTop = candidate.top.coerceIn(safeArea.top, maxTop)
                return HudRect(clampedLeft, clampedTop, clampedLeft + effectiveW, clampedTop + effectiveH)
            }
        }
        return null
    }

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
    ): Map<Hud2dClusterId, Hud2dResolvedClusterPlacement> {
        val safeArea = compute2dSafeArea(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp,
            imeBottomInsetDp = imeBottomInsetDp,
        )
        val resolved = LinkedHashMap<Hud2dClusterId, Hud2dResolvedClusterPlacement>(clusters.size)
        val placedRects = ArrayList<HudRect>(clusters.size + fixedObstacles.size)
        placedRects.addAll(fixedObstacles)

        for (spec in clusters) {
            val isCustom = spec.customPosition != null
            val pos = (spec.customPosition ?: defaultClusterPosition(spec.clusterId, thumbstickPlacement)).clamped()
            var rect = resolveClusterBounds(
                position = pos,
                clusterWidthDp = spec.widthDp,
                clusterHeightDp = spec.heightDp,
                safeArea = safeArea,
                protectedTopEndBounds = protectedTopEndBounds,
                gutterDp = gutterDp,
            )

            // Deterministically resolve overlaps against fixed obstacles and already-placed clusters while staying inside safeArea.
            val effectiveW = rect.width
            val effectiveH = rect.height
            val maxLeft = (safeArea.right - effectiveW).coerceAtLeast(safeArea.left)
            val maxTop = (safeArea.bottom - effectiveH).coerceAtLeast(safeArea.top)
            for (existing in placedRects) {
                if (!rect.overlaps(existing)) continue
                val shifted = trySingleAxisShift(
                    rect = rect,
                    existing = existing,
                    effectiveW = effectiveW,
                    effectiveH = effectiveH,
                    safeArea = safeArea,
                    maxLeft = maxLeft,
                    maxTop = maxTop,
                    protectedTopEndBounds = protectedTopEndBounds,
                    gutterDp = gutterDp,
                    isBlocked = { candidate -> placedRects.any { it.overlaps(candidate) } },
                )
                if (shifted != null) {
                    rect = shifted
                }
            }

            // If all single-axis shifts around blocking rects were obstructed (e.g. shorter landscape viewports),
            // deterministically select the nearest open safe-area grid slot clearing protectedTopEndBounds and placedRects.
            if (placedRects.any { rect.overlaps(it) }) {
                val bestFallback = findNearestOpenGridRect(
                    targetLeft = rect.left,
                    targetTop = rect.top,
                    effectiveW = effectiveW,
                    effectiveH = effectiveH,
                    safeArea = safeArea,
                    maxLeft = maxLeft,
                    maxTop = maxTop,
                    protectedTopEndBounds = protectedTopEndBounds,
                    isBlocked = { candidate -> placedRects.any { it.overlaps(candidate) } },
                )
                if (bestFallback != null) {
                    rect = bestFallback
                }
            }

            placedRects.add(rect)
            val resolvedSnappedPosition = normalizedPositionFromOffset(
                topLeftXDp = rect.left,
                topLeftYDp = rect.top,
                clusterWidthDp = effectiveW,
                clusterHeightDp = effectiveH,
                safeArea = safeArea,
                snapToGrid = true,
            )
            resolved[spec.clusterId] = Hud2dResolvedClusterPlacement(
                clusterId = spec.clusterId,
                bounds = rect,
                snappedPosition = resolvedSnappedPosition,
                isCustom = isCustom,
            )
        }
        return resolved
    }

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
    ): Hud2dDragPreviewResult {
        val safeArea = context.safeArea
        val clampedCandidate = candidatePosition.clamped()
        val unprotectedRawBounds = resolveClusterBounds(
            position = clampedCandidate,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = null,
            gutterDp = context.gutterDp,
        )
        var rect = resolveClusterBounds(
            position = clampedCandidate,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gutterDp = context.gutterDp,
        )

        fun isBlocked(candidate: HudRect): Boolean {
            for (i in context.fixedObstacles.indices) {
                if (context.fixedObstacles[i].overlaps(candidate)) return true
            }
            for ((siblingId, siblingBounds) in context.resolvedSiblingBounds) {
                if (siblingId != clusterId && siblingBounds.overlaps(candidate)) return true
            }
            return false
        }

        val effectiveW = rect.width
        val effectiveH = rect.height
        val maxLeft = (safeArea.right - effectiveW).coerceAtLeast(safeArea.left)
        val maxTop = (safeArea.bottom - effectiveH).coerceAtLeast(safeArea.top)

        for (i in context.fixedObstacles.indices) {
            val existing = context.fixedObstacles[i]
            if (!rect.overlaps(existing)) continue
            val shifted = trySingleAxisShift(
                rect = rect,
                existing = existing,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = context.protectedTopEndBounds,
                gutterDp = context.gutterDp,
                isBlocked = ::isBlocked,
            )
            if (shifted != null) {
                rect = shifted
            }
        }
        for ((siblingId, existing) in context.resolvedSiblingBounds) {
            if (siblingId == clusterId || !rect.overlaps(existing)) continue
            val shifted = trySingleAxisShift(
                rect = rect,
                existing = existing,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = context.protectedTopEndBounds,
                gutterDp = context.gutterDp,
                isBlocked = ::isBlocked,
            )
            if (shifted != null) {
                rect = shifted
            }
        }

        if (isBlocked(rect)) {
            val bestFallback = findNearestOpenGridRect(
                targetLeft = rect.left,
                targetTop = rect.top,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = context.protectedTopEndBounds,
                isBlocked = ::isBlocked,
            )
            if (bestFallback != null) {
                rect = bestFallback
            }
        }

        var resolvedSnappedPosition = normalizedPositionFromOffset(
            topLeftXDp = rect.left,
            topLeftYDp = rect.top,
            clusterWidthDp = effectiveW,
            clusterHeightDp = effectiveH,
            safeArea = safeArea,
            snapToGrid = true,
        )

        // Ensure commit-to-recomposition parity: committing resolvedSnappedPosition must resolve
        // to the exact previewed bounds without shifting on recomposition.
        val committedRawRect = resolveClusterBounds(
            position = resolvedSnappedPosition,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = context.protectedTopEndBounds,
            gutterDp = context.gutterDp,
        )
        if (!isBlocked(committedRawRect)) {
            rect = committedRawRect
        } else {
            val openGridRect = findNearestOpenGridRect(
                targetLeft = rect.left,
                targetTop = rect.top,
                effectiveW = effectiveW,
                effectiveH = effectiveH,
                safeArea = safeArea,
                maxLeft = maxLeft,
                maxTop = maxTop,
                protectedTopEndBounds = context.protectedTopEndBounds,
                isBlocked = ::isBlocked,
            )
            if (openGridRect != null) {
                rect = openGridRect
                resolvedSnappedPosition = normalizedPositionFromOffset(
                    topLeftXDp = rect.left,
                    topLeftYDp = rect.top,
                    clusterWidthDp = effectiveW,
                    clusterHeightDp = effectiveH,
                    safeArea = safeArea,
                    snapToGrid = true,
                )
            } else if (context.clusters.isNotEmpty()) {
                val updatedSpecs = context.clusters.map { spec ->
                    if (spec.clusterId == clusterId) {
                        spec.copy(
                            widthDp = clusterWidthDp,
                            heightDp = clusterHeightDp,
                            customPosition = resolvedSnappedPosition,
                        )
                    } else {
                        spec
                    }
                }
                val solved = solve2dClusterLayout(
                    viewportWidthDp = context.viewportWidthDp,
                    viewportHeightDp = context.viewportHeightDp,
                    clusters = updatedSpecs,
                    layoutSettings = context.layoutSettings,
                    thumbstickPlacement = context.thumbstickPlacement,
                    protectedTopEndBounds = context.protectedTopEndBounds,
                    gutterDp = context.gutterDp,
                    trailingDrawerClearanceDp = context.trailingDrawerClearanceDp,
                    imeBottomInsetDp = context.imeBottomInsetDp,
                    fixedObstacles = context.fixedObstacles,
                )
                solved[clusterId]?.let { fallbackPlacement ->
                    rect = fallbackPlacement.bounds
                    resolvedSnappedPosition = fallbackPlacement.snappedPosition
                }
            }
        }

        val wasDeflected =
            kotlin.math.abs(rect.left - unprotectedRawBounds.left) > 0.5f ||
                kotlin.math.abs(rect.top - unprotectedRawBounds.top) > 0.5f
        return Hud2dDragPreviewResult(
            placement = Hud2dResolvedClusterPlacement(
                clusterId = clusterId,
                bounds = rect,
                snappedPosition = resolvedSnappedPosition,
                isCustom = true,
            ),
            wasDeflected = wasDeflected,
            rawBounds = unprotectedRawBounds,
        )
    }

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
    ): Hud2dDragPreviewResult {
        val safeArea = compute2dSafeArea(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp,
            imeBottomInsetDp = imeBottomInsetDp,
        )
        val currentPlacements = solve2dClusterLayout(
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
        val context = Hud2dDragPreviewContext(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            safeArea = safeArea,
            clusters = clusters,
            resolvedSiblingBounds = currentPlacements.mapValues { (_, value) -> value.bounds },
            layoutSettings = layoutSettings,
            thumbstickPlacement = thumbstickPlacement,
            protectedTopEndBounds = protectedTopEndBounds,
            gutterDp = gutterDp,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp,
            imeBottomInsetDp = imeBottomInsetDp,
            fixedObstacles = fixedObstacles,
        )
        return resolveDragPreview(
            clusterId = clusterId,
            candidatePosition = candidatePosition,
            clusterWidthDp = clusterWidthDp,
            clusterHeightDp = clusterHeightDp,
            context = context,
        )
    }
}

/**
 * Three-detent vertical sizing model for the unified non-modal docked viewport host on [WorldScreen].
 */
internal enum class DockedViewportDetent {
    /** Collapsed to header-only peek bar so almost the entire 3D viewport is unobstructed. */
    PEEK,

    /** Compact docked height (~36% of viewport height) for live tweaking while orbiting the 3D scene. */
    COMPACT,

    /** Expanded docked height (~56% of viewport height) for deeper editing without covering the upper viewport. */
    EXPANDED,
}

/**
 * Outcome of a completed vertical drag or fling gesture on the docked viewport sheet handle.
 */
internal sealed interface DockedViewportDragOutcome {
    /** Snap the docked sheet to [detent]. */
    data class Snap(val detent: DockedViewportDetent) : DockedViewportDragOutcome

    /** Dismiss the active docked tool after a downward fling or deep drag from [DockedViewportDetent.PEEK]. */
    data object Dismiss : DockedViewportDragOutcome
}

/**
 * Pure, JVM-testable detent math for the interactive vertical drag handle on the unified
 * docked viewport host.
 */
internal object DockedViewportDetentMath {
    const val COMPACT_HEIGHT_FRACTION: Float = 0.36f
    const val EXPANDED_HEIGHT_FRACTION: Float = 0.56f
    const val DEFAULT_PEEK_HEIGHT_DP: Float = 112f
    const val MIN_COMPACT_HEIGHT_DP: Float = 180f
    const val MIN_EXPANDED_HEIGHT_DP: Float = 240f
    const val FLING_VELOCITY_THRESHOLD_PX_PER_SEC: Float = 600f
    const val DISMISS_DRAG_THRESHOLD_DP: Float = 56f

    fun heightForDetent(
        detent: DockedViewportDetent,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): Dp {
        val safePeek = peekHeight.coerceAtLeast(72.dp)
        val expanded = if (viewportHeight > 0.dp) {
            (viewportHeight * EXPANDED_HEIGHT_FRACTION).coerceAtLeast(MIN_EXPANDED_HEIGHT_DP.dp)
        } else {
            420.dp
        }
        val compact = if (viewportHeight > 0.dp) {
            (viewportHeight * COMPACT_HEIGHT_FRACTION)
                .coerceAtLeast(MIN_COMPACT_HEIGHT_DP.dp)
                .coerceAtMost(expanded)
        } else {
            280.dp
        }
        return when (detent) {
            DockedViewportDetent.PEEK -> safePeek.coerceAtMost(compact)
            DockedViewportDetent.COMPACT -> compact
            DockedViewportDetent.EXPANDED -> expanded
        }
    }

    /**
     * Resolves a completed vertical drag/fling from [startDetent].
     *
     * Starting from [DockedViewportDetent.PEEK], a downward fling
     * (`velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC` with non-negative downward drag)
     * or a deep downward drag (`dragDeltaDp >= DISMISS_DRAG_THRESHOLD_DP`) returns
     * [DockedViewportDragOutcome.Dismiss]. Drags starting from [DockedViewportDetent.COMPACT] or
     * [DockedViewportDetent.EXPANDED] always snap between detents via [resolveSnapDetent].
     */
    fun resolveDragOutcome(
        startDetent: DockedViewportDetent,
        dragDeltaDp: Dp,
        velocityPxPerSec: Float,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): DockedViewportDragOutcome {
        if (startDetent == DockedViewportDetent.PEEK) {
            val isDownwardFling = velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC && dragDeltaDp >= 0.dp
            val isDeepDownwardDrag = dragDeltaDp >= DISMISS_DRAG_THRESHOLD_DP.dp
            if (isDownwardFling || isDeepDownwardDrag) {
                return DockedViewportDragOutcome.Dismiss
            }
        }

        val startHeight = heightForDetent(startDetent, viewportHeight, peekHeight)
        val peekH = heightForDetent(DockedViewportDetent.PEEK, viewportHeight, peekHeight)
        val expandedH = heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight, peekHeight)
        val finalHeight = (startHeight - dragDeltaDp).coerceIn(peekH, expandedH)
        return DockedViewportDragOutcome.Snap(
            resolveSnapDetent(
                currentHeight = finalHeight,
                velocityPxPerSec = velocityPxPerSec,
                viewportHeight = viewportHeight,
                peekHeight = peekHeight,
            ),
        )
    }

    /**
     * Snaps a vertical drag/fling to the target [DockedViewportDetent].
     *
     * Negative [velocityPxPerSec] means dragging upward (expanding the panel);
     * positive [velocityPxPerSec] means dragging downward (collapsing the panel).
     */
    fun resolveSnapDetent(
        currentHeight: Dp,
        velocityPxPerSec: Float,
        viewportHeight: Dp,
        peekHeight: Dp = DEFAULT_PEEK_HEIGHT_DP.dp,
    ): DockedViewportDetent {
        val peekH = heightForDetent(DockedViewportDetent.PEEK, viewportHeight, peekHeight).value
        val compactH = heightForDetent(DockedViewportDetent.COMPACT, viewportHeight, peekHeight).value
        val expandedH = heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight, peekHeight).value
        val h = currentHeight.value

        if (velocityPxPerSec <= -FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h < (peekH + compactH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.EXPANDED
            }
        }
        if (velocityPxPerSec >= FLING_VELOCITY_THRESHOLD_PX_PER_SEC) {
            return if (h > (compactH + expandedH) * 0.5f) {
                DockedViewportDetent.COMPACT
            } else {
                DockedViewportDetent.PEEK
            }
        }

        val peekMid = (peekH + compactH) * 0.5f
        val compactMid = (compactH + expandedH) * 0.5f
        return when {
            h < peekMid -> DockedViewportDetent.PEEK
            h < compactMid -> DockedViewportDetent.COMPACT
            else -> DockedViewportDetent.EXPANDED
        }
    }

    fun nextCycleDetent(current: DockedViewportDetent): DockedViewportDetent = when (current) {
        DockedViewportDetent.EXPANDED -> DockedViewportDetent.COMPACT
        DockedViewportDetent.COMPACT -> DockedViewportDetent.PEEK
        DockedViewportDetent.PEEK -> DockedViewportDetent.EXPANDED
    }

    fun togglePeek(
        current: DockedViewportDetent,
        lastNonPeekDetent: DockedViewportDetent,
    ): DockedViewportDetent = if (current == DockedViewportDetent.PEEK) {
        if (lastNonPeekDetent == DockedViewportDetent.PEEK) {
            DockedViewportDetent.EXPANDED
        } else {
            lastNonPeekDetent
        }
    } else {
        DockedViewportDetent.PEEK
    }
}

/**
 * Responsive placement mode for `world_docked_tool_host` across phone and tablet breakpoints.
 */
internal enum class DockedToolHostPlacement {
    /** Compact phone (`< 600.dp`): bottom-center docked sheet with 3 vertical detents. */
    BOTTOM_SHEET,

    /** Tablet / wide viewport (`>= 600.dp`): `340.dp` trailing side drawer leaving the 3D center unobstructed. */
    TRAILING_SIDE_DRAWER,
}

/**
 * Resolved responsive geometry and HUD clearance for `world_docked_tool_host`.
 */
internal data class DockedToolHostLayout(
    val placement: DockedToolHostPlacement,
    val widthDp: Dp,
    val maxHeightDp: Dp,
    val topClearanceDp: Dp,
    val trailingReservedWidthDp: Dp,
    val isShortViewport: Boolean,
)

/**
 * Computes responsive placement, size, and trailing clearance for `world_docked_tool_host`:
 * - Compact phones (`< HUD_COMPACT_PHONE_MAX_WIDTH` / `600.dp`): bottom-center sheet capped at
 *   [HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH] (`560.dp`) and `56%` expanded viewport height.
 * - Tablets and wide viewports (`>= 600.dp`): `340.dp` trailing side drawer docked cleanly below
 *   the top-end HUD control bar, preserving full vertical scrollable height on short landscape
 *   viewports (`< 480.dp`) and exposing [DockedToolHostLayout.trailingReservedWidthDp] so other
 *   HUD slots clear the panel without overlap.
 */
internal fun computeDockedToolHostLayout(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    hudTopClearance: Dp,
    extraTopPadding: Dp = 0.dp,
    extraHorizontalPadding: Dp = 0.dp,
    extraBottomPadding: Dp = 0.dp,
    expandedFullWidth: Boolean = false,
    drawerWidth: Dp = HUD_DOCKED_SIDE_DRAWER_WIDTH,
    bottomSheetMaxWidth: Dp = HUD_DOCKED_BOTTOM_SHEET_MAX_WIDTH,
    edgeMargin: Dp = HUD_DOCKED_SIDE_DRAWER_MARGIN,
    gutter: Dp = HUD_SLOT_HORIZONTAL_GUTTER,
    foldableSafePanes: WorldHudFoldableSafePaneMetrics = WorldHudFoldableSafePaneMetrics.unconstrained(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    ),
): DockedToolHostLayout {
    val isShortViewport = viewportHeightDp > 0.dp && viewportHeightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    if (viewportWidthDp < HUD_COMPACT_PHONE_MAX_WIDTH) {
        val constrainedWidthDp = if (foldableSafePanes.isBookConstrained) {
            minOf(viewportWidthDp, foldableSafePanes.bottomPaneWidthDp)
        } else {
            viewportWidthDp
        }
        val constrainedHeightDp = if (foldableSafePanes.isTabletopConstrained) {
            minOf(viewportHeightDp, foldableSafePanes.bottomPaneHeightDp)
        } else {
            viewportHeightDp
        }
        val availableWidth = (constrainedWidthDp - edgeMargin * 2).coerceAtLeast(0.dp)
        val width = if (expandedFullWidth) {
            availableWidth
        } else {
            minOf(bottomSheetMaxWidth, availableWidth)
        }
        val expandedMaxHeight = if (expandedFullWidth && constrainedHeightDp > 0.dp) {
            val topAllowance = if (foldableSafePanes.isTabletopConstrained) edgeMargin else hudTopClearance
            (constrainedHeightDp - topAllowance - edgeMargin - extraBottomPadding)
                .coerceAtLeast(DockedViewportDetentMath.MIN_EXPANDED_HEIGHT_DP.dp)
                .coerceAtMost((constrainedHeightDp - edgeMargin).coerceAtLeast(DockedViewportDetentMath.MIN_COMPACT_HEIGHT_DP.dp))
        } else {
            DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, constrainedHeightDp)
        }
        return DockedToolHostLayout(
            placement = DockedToolHostPlacement.BOTTOM_SHEET,
            widthDp = width,
            maxHeightDp = expandedMaxHeight,
            topClearanceDp = edgeMargin,
            trailingReservedWidthDp = 0.dp,
            isShortViewport = isShortViewport,
        )
    }

    // Trailing side drawer sits under Slot 2 (Top-End), which is a single 48dp control row
    // (HUD_MIN_TOP_BAR_HEIGHT = 58.dp + 8.dp gutter), so a tall Top-Start stats stack never crushes
    // the drawer on short landscape viewports (< 480.dp).
    // In TABLETOP posture the drawer is hosted inside the lower hinge-safe pane below the hinge,
    // so only the inner edge margin is needed at the top of that pane.
    val topEndClearance = computeHudTopClearance(0.dp) + extraTopPadding
    val topClearance = when {
        foldableSafePanes.isTabletopConstrained -> edgeMargin
        isShortViewport -> topEndClearance
        else -> maxOf(topEndClearance, minOf(hudTopClearance, topEndClearance))
    }
    val bottomMargin = edgeMargin + extraBottomPadding
    val horizontalEdge = edgeMargin + extraHorizontalPadding
    val width = if (foldableSafePanes.isBookConstrained) {
        val paneAvailableWidth = (foldableSafePanes.bottomPaneWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp)
        if (expandedFullWidth) {
            paneAvailableWidth
        } else {
            drawerWidth.coerceAtMost(paneAvailableWidth)
        }
    } else if (expandedFullWidth) {
        (viewportWidthDp - horizontalEdge * 2).coerceAtLeast(drawerWidth)
    } else {
        drawerWidth.coerceAtMost((viewportWidthDp - horizontalEdge * 2).coerceAtLeast(0.dp))
    }
    val effectiveHeightDp = if (foldableSafePanes.isTabletopConstrained) {
        foldableSafePanes.bottomPaneHeightDp.coerceAtLeast(0.dp)
    } else {
        viewportHeightDp
    }
    val maxHeight = if (foldableSafePanes.isTabletopConstrained) {
        (effectiveHeightDp - topClearance - bottomMargin).coerceAtLeast(0.dp)
    } else if (effectiveHeightDp > 0.dp) {
        val rawAvailable = effectiveHeightDp - topClearance - bottomMargin
        rawAvailable.coerceAtLeast(
            minOf(DockedViewportDetentMath.MIN_COMPACT_HEIGHT_DP.dp, (effectiveHeightDp - edgeMargin).coerceAtLeast(120.dp)),
        )
    } else {
        560.dp
    }
    val rawTrailingReserved = width + horizontalEdge + gutter
    val trailingReserved = if (foldableSafePanes.isBookConstrained) {
        minOf(rawTrailingReserved, foldableSafePanes.bottomPaneWidthDp.coerceAtLeast(0.dp))
    } else {
        rawTrailingReserved
    }
    return DockedToolHostLayout(
        placement = DockedToolHostPlacement.TRAILING_SIDE_DRAWER,
        widthDp = width,
        maxHeightDp = maxHeight,
        topClearanceDp = topClearance,
        trailingReservedWidthDp = trailingReserved,
        isShortViewport = isShortViewport,
    )
}

/**
 * Computes a viewport-proportional max-height cap for [WorldActionSheet] so long object/avatar
 * action lists scroll internally without obscuring the upper 3D scene.
 */
internal fun computeWorldActionSheetMaxHeight(windowHeight: Dp): Dp = if (windowHeight > 0.dp) {
    (windowHeight * DockedViewportDetentMath.EXPANDED_HEIGHT_FRACTION)
        .coerceAtLeast(DockedViewportDetentMath.MIN_EXPANDED_HEIGHT_DP.dp)
} else {
    420.dp
}

internal const val ANALOG_TURN_THRESHOLD = 0.01f

internal fun analogTurnDirection(turnRate: Float): Int = when {
    turnRate > ANALOG_TURN_THRESHOLD -> 1
    turnRate < -ANALOG_TURN_THRESHOLD -> -1
    else -> 0
}

/**
 * Persists accumulated decoupled avatar yaw across 16ms/33ms control ticks in [WorldScreen]
 * so intermediate ticks between 96ms simulator dispatches are never discarded, and discrete
 * turn pulses apply deltas without zeroing active forward/strafe/vertical movement.
 */
internal class DecoupledYawAccumulator(initialYaw: Float = 0f) {
    var yaw: Float = CameraRig.wrapAngle(initialYaw)
        private set
    private var lastSyncedSessionYaw: Float = yaw
    private var hasUnflushedDelta: Boolean = false

    fun reset(sessionBodyYaw: Float) {
        val wrapped = CameraRig.wrapAngle(sessionBodyYaw)
        yaw = wrapped
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    fun applyPulse(deltaYaw: Float, sessionBodyYaw: Float): Float {
        syncExternalIfChanged(sessionBodyYaw)
        if (deltaYaw != 0f) {
            yaw = CameraRig.wrapAngle(yaw + deltaYaw)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun step(
        sessionBodyYaw: Float,
        coupled: Boolean,
        activeTurnRate: Float,
        turnSpeedRadPerSec: Float,
        dt: Float,
        decoupledTurnActive: Boolean,
    ): Float {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        val externalChanged = abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f
        if (coupled || externalChanged) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
            return yaw
        }
        if (!decoupledTurnActive && !hasUnflushedDelta) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            return yaw
        }
        if (abs(activeTurnRate) > ANALOG_TURN_THRESHOLD) {
            yaw = CameraRig.wrapAngle(yaw + activeTurnRate * turnSpeedRadPerSec * dt)
            hasUnflushedDelta = true
        }
        return yaw
    }

    fun onDispatched(dispatchedYaw: Float) {
        val wrapped = CameraRig.wrapAngle(dispatchedYaw)
        lastSyncedSessionYaw = wrapped
        hasUnflushedDelta = false
    }

    private fun syncExternalIfChanged(sessionBodyYaw: Float) {
        val wrappedSession = CameraRig.wrapAngle(sessionBodyYaw)
        if (abs(CameraRig.wrapAngle(wrappedSession - lastSyncedSessionYaw)) > 1e-4f) {
            yaw = wrappedSession
            lastSyncedSessionYaw = wrappedSession
            hasUnflushedDelta = false
        }
    }
}

/**
 * Evaluates whether [SoundRadarOverlay] and background radar telemetry should be suppressed.
 *
 * Returns `true` during Zen mode, 360 capture, docked viewport tool hosts, AR passthrough,
 * soft keyboard (IME) input, or any open modal sheet/prompt/inspector overlay.
 * During `hud2dEditLayoutMode`, [SoundRadarOverlay] remains unsuppressed so it can render a
 * dimmed, non-interactive live preview of its radar ring and edge caption lanes.
 */
@Suppress("UNUSED_PARAMETER")
internal fun resolveSoundRadarOverlaySuppressed(
    zenMode: Boolean,
    capturing360: Boolean,
    dockedViewportHostActive: Boolean,
    hud2dEditLayoutMode: Boolean = false,
    showArPassthroughHud: Boolean,
    imeVisible: Boolean,
    anyOverlayOpen: Boolean,
): Boolean = zenMode ||
    capturing360 ||
    dockedViewportHostActive ||
    showArPassthroughHud ||
    imeVisible ||
    anyOverlayOpen

/**
 * Collects active HUD obstacle rectangles in viewport dp coordinates for [SoundRadarOverlay]
 * obstacle-aware edge lane and center ring layout.
 *
 * Includes top banners, the expanded or collapsed minimap, Movement Pad, Action Cluster,
 * One-Handed Utility Rail (and stacked one-handed thumb dock), macro strip, Desktop Camera HUD,
 * performance/lag telemetry, and any custom 2D cluster placements from [resolved2dClusterPlacements].
 */
internal fun collectSoundRadarHudObstacles(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    thumbstickPlacement: ThumbstickPlacement = ThumbstickPlacement.LEFT,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    resolved2dClusterPlacements: Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> = emptyMap(),
    topBannerBounds: HudRect? = null,
    minimapBounds: HudRect? = null,
    movementPadVisible: Boolean = false,
    movementPadSizeDp: Pair<Float, Float> = 0f to 0f,
    actionClusterVisible: Boolean = false,
    actionClusterSizeDp: Pair<Float, Float> = 0f to 0f,
    perfLagVisible: Boolean = false,
    perfLagSizeDp: Pair<Float, Float> = 0f to 0f,
    oneHandedGeometry: WorldHudOneHandedLayoutGeometry? = null,
    macroStripBounds: HudRect? = null,
    desktopCameraHudObstacles: List<HudRect> = emptyList(),
    topStartEndPaddingDp: Float = 0f,
    perfLagTopOffsetDp: Float = 8f,
    perfLagEndPaddingDp: Float = topStartEndPaddingDp,
    minimapTopClearanceDp: Float = HUD_MIN_TOP_BAR_HEIGHT.value,
    hudBottomClearanceDp: Float = HUD_MIN_BOTTOM_BAR_HEIGHT.value,
    extraHudPadHDp: Float = 0f,
    extraHudPadTopDp: Float = 0f,
    extraHudPadBottomDp: Float = 0f,
    trailingDrawerClearanceDp: Float = 0f,
): List<HudRect> {
    if (!viewportWidthDp.isFinite() || !viewportHeightDp.isFinite() || viewportWidthDp <= 0f || viewportHeightDp <= 0f) {
        return emptyList()
    }
    val obstacles = ArrayList<HudRect>(12)
    fun addIfValid(rect: HudRect?) {
        if (rect == null) return
        if (
            rect.left.isFinite() &&
            rect.top.isFinite() &&
            rect.right.isFinite() &&
            rect.bottom.isFinite() &&
            rect.width > 0f &&
            rect.height > 0f
        ) {
            val _ = obstacles.add(rect)
        }
    }

    addIfValid(topBannerBounds)
    addIfValid(macroStripBounds)
    for (desktopObstacle in desktopCameraHudObstacles) {
        addIfValid(desktopObstacle)
    }

    if (effectiveOneHandedMode.isActive && oneHandedGeometry != null) {
        if (movementPadVisible) {
            addIfValid(oneHandedGeometry.movementPadBounds)
        }
        if (actionClusterVisible) {
            addIfValid(oneHandedGeometry.actionClusterBounds)
        }
        addIfValid(oneHandedGeometry.utilityRailBounds)
        addIfValid(oneHandedGeometry.bannerBounds)
        addIfValid(oneHandedGeometry.chatBarBounds)
        return obstacles
    }

    for (placement in resolved2dClusterPlacements.values) {
        addIfValid(placement.bounds)
    }

    if (!resolved2dClusterPlacements.containsKey(Hud2dClusterId.MINIMAP)) {
        addIfValid(minimapBounds)
    }
    if (
        !resolved2dClusterPlacements.containsKey(Hud2dClusterId.MOVEMENT_PAD) &&
        movementPadVisible &&
        movementPadSizeDp.first > 0f &&
        movementPadSizeDp.second > 0f
    ) {
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = movementPadSizeDp.first,
                clusterHeightDp = movementPadSizeDp.second,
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
            ),
        )
    }
    if (
        !resolved2dClusterPlacements.containsKey(Hud2dClusterId.ACTION_CLUSTER) &&
        actionClusterVisible &&
        actionClusterSizeDp.first > 0f &&
        actionClusterSizeDp.second > 0f
    ) {
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = actionClusterSizeDp.first,
                clusterHeightDp = actionClusterSizeDp.second,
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
            ),
        )
    }
    if (
        !resolved2dClusterPlacements.containsKey(Hud2dClusterId.PERF_LAG) &&
        perfLagVisible &&
        perfLagSizeDp.first > 0f &&
        perfLagSizeDp.second > 0f
    ) {
        addIfValid(
            WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.PERF_LAG,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                clusterWidthDp = perfLagSizeDp.first,
                clusterHeightDp = perfLagSizeDp.second,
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
            ),
        )
    }

    return obstacles
}
