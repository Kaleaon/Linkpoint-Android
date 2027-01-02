package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.world.HudTapMacro

internal data class WorldHudBaseMetrics(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val windowClass: LinkpointWindowClass,
    val foldableSafePanes: WorldHudFoldableSafePaneMetrics,
    val isCompactPane: Boolean,
    val isCompactHeight: Boolean,
    val isTabletViewport: Boolean,
    val isNarrowActionStack: Boolean,
    val isCompactMinimap: Boolean,
    val viewportMaxHeight: Dp,
    val extraHudPadH: Dp,
    val extraHudPadTop: Dp,
    val extraHudPadBottom: Dp,
    val extraHudEndClearance: Dp,
    val chatBarMaxWidth: Dp,
    val isCompactChatBar: Boolean,
    val joystickDiameter: Dp,
    val dpadButtonSize: Dp,
    val movementButtonSize: Dp,
    val movementSpacing: Dp,
    val topEssentialsChipMinHeight: Dp,
    val topEssentialsSpacing: Dp,
    val actionChipMinHeight: Dp,
    val actionSpacing: Dp,
    val chatBarMinHeight: Dp,
    val chatBarScale: Float,
    val effectiveOneHandedMode: OneHandedHudMode,
    val bottomSlots: WorldHudBottomSlots,
    val pick: PickHit?,
    val banner: Pair<PickHit, String>?,
    val dockedViewportHostActive: Boolean,
    val dockedHostLayout: DockedToolHostLayout,
    val dockedTrailingDrawerActive: Boolean,
    val trailingDrawerClearance: Dp,
    val topStartAvailableWidth: Dp,
    val chatBarVisible: Boolean,
    val hudBottomClearance: Dp,
    val stackedHudBottomClearance: Dp,
    val voiceCaptionsBottomLayout: VoiceCaptionsBottomLayout,
    val liveCaptionSupported: Boolean,
    val showLiveCaptionsOverlay: Boolean,
    val anyBottomSheetExpanded: Boolean,
    val protectedTopEndBounds: HudRect,
    val unconsumedHudImeBottomInsetDp: Dp,
    val showArPassthroughHud: Boolean,
    val hudTapMacros: List<HudTapMacro>,
    val hudMacroStripVisible: Boolean,
    val active2dOrientation: Hud2dLayoutOrientation,
    val defaultSlotOccupancy: WorldHudDefaultSlotOccupancy,
    val effectiveCanShowHuds: Boolean,
    val activeQuotaAlert: LandQuotaAlert?,
    val activeTopBanner: TopCenterBannerKind?,
    val activeTopBannerHeightDp: Dp,
    val containerOriginInWindow: IntOffset = IntOffset.Zero,
    val sideToolbarReserves: WorldSideToolbarEdgeBandReserves = WorldSideToolbarEdgeBandReserves(),
    val topLeadingChromeClearanceDp: Dp = 0.dp,
    val topLeadingChromeOccupiedWidthDp: Dp = 0.dp,
    val topCenterChromeClearanceDp: Dp = 0.dp,
    val topCenterChromeOccupiedWidthDp: Dp = 0.dp,
    val hasVerticalRoomForActionCluster: Boolean = true,
)

internal data class WorldHudMacroAndDesktopState(
    val measuredMacroStripHeightDp: Dp,
    val effectiveMacroStripHeightDp: Dp,
    val showMovementPadForMode: Boolean,
    val bottomCenterBandBottomPadding: Dp,
    val macroStripBottomPadding: Dp,
    val showMacroStrip: Boolean,
    val macroStripObstacleBounds: HudRect?,
    val minimapFontScale: Float,
    val minimapLargeTypeEnabled: Boolean,
    val minimapDensityTokens: ResolvedDensityTokens,
    val minimapTopStripHeightDp: Dp,
    val desktopCameraHudPlacement: DesktopCameraHudPlacement?,
    val desktopCameraHudObstacles: List<HudRect>,
)

internal data class WorldHudMinimapAndClusterState(
    val hopItineraryState: HopItineraryUiState,
    val activeHopItinerary: HopItinerary?,
    val minimapClearance: WorldMinimapAndBannerClearance,
    val perfLagTopOffsetDp: Dp,
    val perfLagEndPaddingDp: Dp,
    val perfLagLayout: PerfLagClusterLayout,
    val showHopItineraryContent: Boolean,
    val mountHopItineraryCluster: Boolean,
    val showDesktopCameraHudContent: Boolean,
    val mountDesktopCameraHudCluster: Boolean,
    val showMacroStripContent: Boolean,
    val mountMacroStripCluster: Boolean,
    val desktopTaskbarOnlyObstacles: List<HudRect>,
)

internal data class WorldHudOverlayResolvedState(
    val base: WorldHudBaseMetrics,
    val macroDesktop: WorldHudMacroAndDesktopState,
    val minimapClusters: WorldHudMinimapAndClusterState,
    val metrics: WorldHudLayoutMetrics,
)
