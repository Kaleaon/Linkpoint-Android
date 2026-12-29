package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.viewer.HopItineraryUiState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.removeHudToolbarButton
import app.linkpoint.viewer.setHudToolbarDisplayMode
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import kotlin.math.roundToInt

internal data class WorldHudBaseMetrics(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val foldableSafePanes: WorldHudFoldableSafePaneMetrics,
    val isCompactPhone: Boolean,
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

@Composable
internal fun WorldScreenState.WorldStandardHudOverlayHost(
    modifier: Modifier,
    keypadActive: Boolean,
) {
    var hudContainerOriginInWindow by remember { mutableStateOf(IntOffset.Zero) }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(modifier)
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                if (nextOrigin != hudContainerOriginInWindow) {
                    hudContainerOriginInWindow = nextOrigin
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    waitForUpOrCancellation(pass = PointerEventPass.Final)
                    if (shouldRestoreViewportFocusAfterHudTouch(
                            isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                            anyOverlayOpen = currentAnyOverlayOpen,
                            textInputFocused = host.worldInput.textInputFocused,
                        )
                    ) {
                        hudTouchRestoreNonce++
                    }
                }
            }
            .worldHudFocusAndEscape(
                onFocusChanged = { hasFocus ->
                    composeHudFocused = hasFocus
                    if (!hasFocus) {
                        val wf = hostWindowView.findFocus()
                        surfaceHasViewFocus = wf == null || wf === surfaceViewRef
                    }
                },
                canClearFocusOnEscape = {
                    shouldClearStandardHudFocusOnEscape(
                        isActive = isActive,
                        isInPip = isInPip,
                        theaterCockpitActive = theaterCockpitActive,
                        composeHudFocused = composeHudFocused,
                        anyOverlayOpen = anyOverlayOpen,
                        textInputFocused = textInputFocused,
                        imeVisible = imeVisible,
                    )
                },
                onClearFocusOnEscape = {
                    requestViewportFocus(clearComposeFocus = true)
                },
            ),
    ) {
        val base = rememberWorldHudBaseMetrics(
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            hudContainerOriginInWindow = hudContainerOriginInWindow,
        )
        val macroDesktop = rememberWorldHudMacroAndDesktopState(
            base = base,
            keypadActive = keypadActive,
        )
        val minimapClusters = rememberWorldHudMinimapAndClusterState(
            base = base,
            macroDesktop = macroDesktop,
        )
        val metrics = rememberWorldHudLayoutMetrics(
            base = base,
            macroDesktop = macroDesktop,
            minimapClusters = minimapClusters,
            keypadActive = keypadActive,
        )
        val resolvedState = WorldHudOverlayResolvedState(
            base = base,
            macroDesktop = macroDesktop,
            minimapClusters = minimapClusters,
            metrics = metrics,
        )
        if (
            shouldShowHud2dSnapGridOverlay(
                zenMode = zenMode,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                hudEditLayoutMode = hudEditLayoutMode,
                activeTool = activeTool,
                hasSelectedPick = selectedPick != null,
                camControlsExpanded = camControlsExpanded,
                chatMiniFeedExpanded = chatMiniFeedExpanded,
            )
        ) {
            Hud2dSnapGridOverlay(
                layoutSettings = hudOverlayLayout,
                activeDragGuide = active2dDragGuide,
                trailingDrawerClearanceDp = base.trailingDrawerClearance,
                imeBottomInsetDp = base.unconsumedHudImeBottomInsetDp,
            )
        }
        WorldArOrStandardHudContent(
            boxScope = this,
            state = resolvedState,
            keypadActive = keypadActive,
        )
        WorldSideToolbarDockRails(boxScope = this, state = resolvedState)
        WorldDockedOverlayBand(boxScope = this, metrics = metrics)
        WorldHopItineraryClusterSlot(boxScope = this, state = resolvedState)
        WorldModalToolSheetHost(boxScope = this, metrics = metrics)
        WorldMacroAndDesktopCameraClusters(boxScope = this, state = resolvedState)
    }
}

@Composable
private fun WorldScreenState.WorldSideToolbarDockRails(
    boxScope: BoxScope,
    state: WorldHudOverlayResolvedState,
) {
    val base = state.base
    val metrics = state.metrics
    if (!shouldShowWorldSideToolbarDockRails(
            zenMode = zenMode,
            hasSelectedPick = base.pick != null,
            isOneHandedActive = metrics.isOneHandedActive,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            showArPassthroughHud = base.showArPassthroughHud,
            anyOverlayOpen = anyOverlayOpen,
            dockedViewportHostActive = base.dockedViewportHostActive,
        )
    ) {
        return
    }
    val leftButtons = hudToolbarLayout.buttonsFor(HudToolbarDockEdge.LEFT)
    val rightButtons = hudToolbarLayout.buttonsFor(HudToolbarDockEdge.RIGHT)
    if (leftButtons.isEmpty() && rightButtons.isEmpty()) return

    val activeIndicators = HudToolbarActiveIndicators(
        activeTool = activeTool,
        camControlsExpanded = camControlsExpanded,
        isSeated = isSeated,
        isFlying = isFlying,
        hasVisibleWornHuds = visibleHudIds.isNotEmpty(),
        miniMapVisible = miniMapState.visible,
        aoEnabled = aoRuntime.enabled,
        poserEnabled = avatarPoseState.enabled,
    )
    val onDispatchAction: (String) -> Unit = { actionId ->
        dispatchHudToolbarCatalogAction(
            actionId = actionId,
            host = host,
            onOpenMoreDestination = onOpenMoreDestination,
            onOpenWorldMap = onOpenWorldMap,
            onToggleWorldTool = { tool ->
                if (activeTool == tool) {
                    activeTool = ActiveWorldTool.NONE
                } else {
                    openTool(tool)
                }
            },
            onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
            onToggleFly = {
                if (host.session.state.value == app.linkpoint.core.model.ConnectionState.CONNECTED) {
                    host.session.setFlying(!host.session.isFlying.value)
                }
            },
            onToggleSit = {
                if (host.session.state.value == app.linkpoint.core.model.ConnectionState.CONNECTED) {
                    val _ = host.session.sitOnGround()
                }
            },
            onOpenHudMenu = { hudMenuOpen = true },
        )
    }
    val edgePadding = LocalLinkpointDensity.current.screenPadding + base.extraHudPadH
    val topClearance = hudTopClearance + base.extraHudPadTop
    val bottomClearance = computeWorldSideToolbarDockRailBottomClearanceDp(
        hudBottomClearanceDp = base.hudBottomClearance,
        extraHudPadBottomDp = base.extraHudPadBottom,
        unconsumedHudImeBottomInsetDp = base.unconsumedHudImeBottomInsetDp,
    )

    if (leftButtons.isNotEmpty()) {
        WorldHudToolbarDockSlot(
            boxScope = boxScope,
            metrics = metrics,
            edge = HudToolbarDockEdge.LEFT,
            defaultAlignment = Alignment.CenterStart,
        ) { overlayMetrics ->
            val railBounds = computeWorldSideToolbarDockRailBounds(
                viewportWidthDp = base.maxWidth,
                viewportHeightDp = base.maxHeight,
                paneWidthDp = overlayMetrics.paneWidthDp,
                paneHeightDp = overlayMetrics.paneHeightDp,
                isConstrained = overlayMetrics.isConstrained,
                postureKind = overlayMetrics.postureKind,
                topClearanceDp = topClearance,
                bottomClearanceDp = bottomClearance,
                edgePaddingDp = edgePadding,
                trailingDrawerClearanceDp = base.trailingDrawerClearance,
            )
            WorldHudSideToolbarDockRail(
                edge = HudToolbarDockEdge.LEFT,
                buttonIds = leftButtons,
                displayMode = hudToolbarLayout.displayModeFor(HudToolbarDockEdge.LEFT),
                activeIndicators = activeIndicators,
                enabled = !anyOverlayOpen,
                recessed = chatMiniFeedExpanded,
                maxRailHeightDp = railBounds.maxRailHeightDp,
                maxRailWidthDp = minOf(railBounds.maxRailWidthDp, base.sideToolbarReserves.leftMaxRailWidthDp),
                onDispatchAction = onDispatchAction,
                onRemoveButton = { actionId -> host.removeHudToolbarButton(HudToolbarDockEdge.LEFT, actionId) },
                onOpenToolbarButtons = { toolbarButtonsPickerEdge = HudToolbarDockEdge.LEFT },
                onSelectDisplayMode = { mode -> host.setHudToolbarDisplayMode(HudToolbarDockEdge.LEFT, mode) },
                sideToolbarScale = hudOverlayLayout.sideToolbarScale,
                modifier = Modifier
                    .padding(start = edgePadding, top = topClearance, bottom = railBounds.bottomPaddingDp)
                    .onSizeChanged {
                        leftToolbarRailWidthPx = it.width
                        leftToolbarRailHeightPx = it.height
                    },
            )
        }
    }

    if (rightButtons.isNotEmpty()) {
        WorldHudToolbarDockSlot(
            boxScope = boxScope,
            metrics = metrics,
            edge = HudToolbarDockEdge.RIGHT,
            defaultAlignment = Alignment.CenterEnd,
        ) { overlayMetrics ->
            val railBounds = computeWorldSideToolbarDockRailBounds(
                viewportWidthDp = base.maxWidth,
                viewportHeightDp = base.maxHeight,
                paneWidthDp = overlayMetrics.paneWidthDp,
                paneHeightDp = overlayMetrics.paneHeightDp,
                isConstrained = overlayMetrics.isConstrained,
                postureKind = overlayMetrics.postureKind,
                topClearanceDp = topClearance,
                bottomClearanceDp = bottomClearance,
                edgePaddingDp = edgePadding,
                trailingDrawerClearanceDp = base.trailingDrawerClearance,
                extraEndClearanceDp = base.extraHudEndClearance,
            )
            WorldHudSideToolbarDockRail(
                edge = HudToolbarDockEdge.RIGHT,
                buttonIds = rightButtons,
                displayMode = hudToolbarLayout.displayModeFor(HudToolbarDockEdge.RIGHT),
                activeIndicators = activeIndicators,
                enabled = !anyOverlayOpen,
                recessed = chatMiniFeedExpanded,
                maxRailHeightDp = railBounds.maxRailHeightDp,
                maxRailWidthDp = minOf(railBounds.maxRailWidthDp, base.sideToolbarReserves.rightMaxRailWidthDp),
                onDispatchAction = onDispatchAction,
                onRemoveButton = { actionId -> host.removeHudToolbarButton(HudToolbarDockEdge.RIGHT, actionId) },
                onOpenToolbarButtons = { toolbarButtonsPickerEdge = HudToolbarDockEdge.RIGHT },
                onSelectDisplayMode = { mode -> host.setHudToolbarDisplayMode(HudToolbarDockEdge.RIGHT, mode) },
                sideToolbarScale = hudOverlayLayout.sideToolbarScale,
                modifier = Modifier
                    .padding(end = railBounds.rightEndPaddingDp, top = topClearance, bottom = railBounds.bottomPaddingDp)
                    .onSizeChanged {
                        rightToolbarRailWidthPx = it.width
                        rightToolbarRailHeightPx = it.height
                    },
            )
        }
    }
}

@Composable
private fun WorldScreenState.rememberWorldHudFoldableSafePanes(
    windowPosture: WindowPostureState,
    maxWidth: Dp,
    maxHeight: Dp,
    hudContainerOriginInWindow: IntOffset,
): WorldHudFoldableSafePaneMetrics {
    val layoutDirection = LocalLayoutDirection.current
    return remember(
        windowPosture,
        maxWidth,
        maxHeight,
        layoutDirection,
        density.density,
        hudContainerOriginInWindow,
    ) {
        resolveWorldHudFoldableSafePaneMetrics(
            posture = windowPosture,
            viewportWidthDp = maxWidth,
            viewportHeightDp = maxHeight,
            layoutDirection = layoutDirection,
            density = density.density,
            containerOriginXPx = hudContainerOriginInWindow.x.toFloat(),
            containerOriginYPx = hudContainerOriginInWindow.y.toFloat(),
        )
    }
}

@Composable
private fun WorldScreenState.rememberWorldHudBaseMetrics(
    maxWidth: Dp,
    maxHeight: Dp,
    hudContainerOriginInWindow: IntOffset,
): WorldHudBaseMetrics {
    val windowPosture = LocalWindowPosture.current
    val hudWindowClass = classifyLinkpointWindowClass(
        widthDp = maxWidth.value,
        heightDp = maxHeight.value,
        posture = windowPosture,
    )
    val foldableSafePanes = rememberWorldHudFoldableSafePanes(
        windowPosture = windowPosture,
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        hudContainerOriginInWindow = hudContainerOriginInWindow,
    )
    val isCompactPhone = hudWindowClass.isCompactPhone
    val isCompactHeight = maxHeight > 0.dp && maxHeight < HUD_SHORT_VIEWPORT_MAX_HEIGHT
    val isTabletViewport = hudWindowClass.useTabletHud
    val isNarrowActionStack = maxWidth < HUD_NARROW_ACTION_STACK_MAX_WIDTH
    val isCompactMinimap = maxWidth < HUD_COMPACT_MINIMAP_MAX_WIDTH
    val extraHudPadH = hudOverlayLayout.overlayExtraHorizontalInsetDp.dp
    val extraHudPadTop = hudOverlayLayout.overlayExtraTopInsetDp.dp
    val extraHudPadBottom = hudOverlayLayout.overlayExtraBottomInsetDp.dp +
        LocalWorldHudExtraBottomClearance.current
    val extraHudEndClearance = LocalWorldHudExtraEndClearance.current
    val effectiveOneHandedMode = resolveEffectiveOneHandedHudMode(
        requestedMode = hudOverlayLayout.oneHandedMode,
        windowClass = hudWindowClass,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
    )
    val bottomSlots = WorldHudSlotLayout.resolve(thumbstickPlacement, effectiveOneHandedMode)
    val pick = selectedPick
    val dockedViewportHostActive = !zenMode &&
        pick == null &&
        !showSnapshotPreview &&
        !isHidingCaptureOverlaysForSnapshot &&
        (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT || camControlsExpanded)
    val effectiveDockedWidthTier = if (camControlsExpanded) {
        DockedToolHostWidthTier.STANDARD_DRAWER
    } else {
        activeTool.dockedWidthTier
    }
    val dockedHostLayout = computeDockedToolHostLayout(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        hudTopClearance = hudTopClearance,
        extraTopPadding = extraHudPadTop,
        extraHorizontalPadding = extraHudPadH,
        extraBottomPadding = extraHudPadBottom,
        expandedFullWidth = activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded,
        widthTier = effectiveDockedWidthTier,
        preferCompactWidth = dockedDetent == DockedViewportDetent.PEEK,
        foldableSafePanes = foldableSafePanes,
    )
    val dockedTrailingDrawerActive = dockedViewportHostActive &&
        dockedHostLayout.placement == DockedToolHostPlacement.TRAILING_SIDE_DRAWER
    val trailingDrawerClearance = if (dockedTrailingDrawerActive) dockedHostLayout.trailingReservedWidthDp else 0.dp
    val anyBottomSheetExpanded = camControlsExpanded ||
        activeTool != ActiveWorldTool.NONE ||
        pick != null ||
        sharedMediaTarget != null ||
        visualLensTarget != null ||
        inspectAvatarAttachmentsTarget != null ||
        quickBuyTarget != null ||
        chatMiniFeedExpanded
    val showArPassthroughHud = cameraPassthroughState.active &&
        !zenMode &&
        !anyBottomSheetExpanded &&
        !showSnapshotPreview &&
        !hud2dEditLayoutMode &&
        !hudEditLayoutMode
    val leftRailButtons = hudToolbarLayout.buttonsFor(HudToolbarDockEdge.LEFT)
    val rightRailButtons = hudToolbarLayout.buttonsFor(HudToolbarDockEdge.RIGHT)
    val sideRailsVisible = shouldShowWorldSideToolbarDockRails(
        zenMode = zenMode,
        hasSelectedPick = pick != null,
        isOneHandedActive = effectiveOneHandedMode.isActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        showArPassthroughHud = showArPassthroughHud,
        anyOverlayOpen = anyOverlayOpen,
        dockedViewportHostActive = dockedViewportHostActive,
    )
    LaunchedEffect(sideRailsVisible, leftRailButtons.isEmpty(), rightRailButtons.isEmpty()) {
        if (!sideRailsVisible || leftRailButtons.isEmpty()) {
            leftToolbarRailWidthPx = 0
            leftToolbarRailHeightPx = 0
        }
        if (!sideRailsVisible || rightRailButtons.isEmpty()) {
            rightToolbarRailWidthPx = 0
            rightToolbarRailHeightPx = 0
        }
    }
    val chatBarLook = LocalLinkpointLook.current
    val sideToolbarReserves = resolveWorldSideToolbarEdgeBandReserves(
        visible = sideRailsVisible,
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        leftButtonCount = leftRailButtons.size,
        rightButtonCount = rightRailButtons.size,
        leftDisplayMode = hudToolbarLayout.displayModeFor(HudToolbarDockEdge.LEFT),
        rightDisplayMode = hudToolbarLayout.displayModeFor(HudToolbarDockEdge.RIGHT),
        sideToolbarScale = hudOverlayLayout.sideToolbarScale,
        topClearanceDp = hudTopClearance + extraHudPadTop,
        bottomClearanceDp = computeWorldSideToolbarDockRailBottomClearanceDp(HUD_MIN_BOTTOM_BAR_HEIGHT, extraHudPadBottom, 0.dp),
        edgePaddingDp = LocalLinkpointDensity.current.screenPadding + extraHudPadH,
        trailingDrawerClearanceDp = trailingDrawerClearance,
        extraEndClearanceDp = extraHudEndClearance,
        baseSpacingDp = chatBarLook.densityTokens.listSpacing,
        measuredLeftWidthDp = with(density) { leftToolbarRailWidthPx.toDp() },
        measuredLeftHeightDp = with(density) { leftToolbarRailHeightPx.toDp() },
        measuredRightWidthDp = with(density) { rightToolbarRailWidthPx.toDp() },
        measuredRightHeightDp = with(density) { rightToolbarRailHeightPx.toDp() },
        foldableSafePanes = foldableSafePanes,
    )
    val measuredTaskbarToggleWidthDp = with(density) { desktopCameraHudTaskbarWidthPx.toDp() }.let { measured ->
        if (measured > 0.dp) measured else Dp.Unspecified
    }
    val chatBarMaxWidth = computeChatBarMaxWidthDp(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        scale = hudOverlayLayout.chatBarScale,
        extraHorizontalInsetDp = extraHudPadH,
        hasDesktopTaskbar = hasDesktopTaskbar,
        safePaneWidthDp = if (foldableSafePanes.isBookConstrained) {
            foldableSafePanes.bottomPaneWidthDp
        } else {
            Dp.Unspecified
        },
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
        measuredTaskbarToggleWidthDp = measuredTaskbarToggleWidthDp,
        sideToolbarStartClearanceDp = sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearanceDp = sideToolbarReserves.rightReservedWidthDp,
    )
    val chatBarCompactThreshold = computeScaledChatBarCompactThresholdDp(
        chatBarScale = hudOverlayLayout.chatBarScale,
        densityTokens = chatBarLook.densityTokens,
        isCommandPromptChrome = chatBarLook.isCommandPromptChrome,
        hasRetroInputWell = chatBarLook.retroControlBevel.enabled,
        fontScale = currentEffectiveFontScale(),
        layoutDensity = density.density,
    )
    val isCompactChatBar = minOf(maxWidth, chatBarMaxWidth) < chatBarCompactThreshold
    val joystickDiameter = computeJoystickDiameter(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        scale = hudOverlayLayout.movementPadScale,
        extraHorizontalInsetDp = extraHudPadH,
        extraBottomInsetDp = extraHudPadBottom,
    )
    val dpadButtonSize = computeDpadButtonSizeDp(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        scale = hudOverlayLayout.movementPadScale,
        extraHorizontalInsetDp = extraHudPadH,
        extraBottomInsetDp = extraHudPadBottom,
    )
    val active2dOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = maxWidth.value,
        viewportHeightDp = maxHeight.value,
    )
    val defaultSlotOccupancy = resolveWorldHudDefaultSlotOccupancy(
        activeClusterPositions = hudOverlayLayout.clusterPositionsFor(active2dOrientation),
        effectiveOneHandedMode = effectiveOneHandedMode,
        dockedTrailingDrawerActive = dockedTrailingDrawerActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
    )
    val chatBarVisible = !zenMode && pick == null && hudVisibility.showBottomChatBar
    val showChatBarContent = chatBarVisible &&
        activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT &&
        !camControlsExpanded
    val liveCaptionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    val liveVoiceState by host.session.voice.state.collectAsStateWithLifecycle()
    val showLiveCaptionsOverlay = shouldShowLiveCaptionsOverlay(
        supported = liveCaptionState.supported,
        enabled = liveCaptionState.enabled,
        voiceConnected = liveVoiceState == app.linkpoint.core.voice.VoiceSessionState.CONNECTED,
        hasTranscript = liveCaptionState.hasTranscript,
        zenMode = zenMode,
        camControlsExpanded = camControlsExpanded,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        activeToolPresentationMode = activeTool.presentationMode,
    )
    val showLiveCaptionsPlaceholder = !showLiveCaptionsOverlay && shouldShowLiveCaptionsPlaceholder(
        supported = liveCaptionState.supported,
        zenMode = zenMode,
        camControlsExpanded = camControlsExpanded,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        activeToolPresentationMode = activeTool.presentationMode,
        isOneHandedActive = effectiveOneHandedMode.isActive,
    )
    val chatBarMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.chatBarScale)
    val (hudBottomClearance, stackedHudBottomClearance, voiceCaptionsBottomLayout) = resolveWorldHudBottomClearances(
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        isNarrowActionStack = isNarrowActionStack,
        isTabletViewport = isTabletViewport,
        joystickDiameter = joystickDiameter,
        bottomSlots = bottomSlots,
        chatBarVisible = chatBarVisible,
        showChatBarContent = showChatBarContent,
        voiceCaptionsVisible = showLiveCaptionsOverlay || showLiveCaptionsPlaceholder,
        isCompactChatBar = isCompactChatBar,
        chatBarMaxWidth = chatBarMaxWidth,
        chatBarMinHeight = chatBarMinHeight,
        extraHudPadH = extraHudPadH,
        extraHudPadBottom = extraHudPadBottom,
        trailingDrawerClearance = trailingDrawerClearance,
        horizontalEdgePaddingDp = chatBarLook.densityTokens.textButtonHorizontalPadding + extraHudPadH,
        compactSpacing = chatBarLook.densityTokens.compactSpacing,
        microSpacing = chatBarLook.densityTokens.microSpacing,
        sideToolbarStartClearanceDp = sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearanceDp = sideToolbarReserves.rightReservedWidthDp,
        defaultSlotOccupancy = defaultSlotOccupancy,
    )
    val hudTapMacros by host.hudTapMacros.collectAsStateWithLifecycle()
    val hudMacroStripVisible by host.hudMacroStripVisible.collectAsStateWithLifecycle()
    val effectiveCanShowHuds = SharedHudControlCoordinator.canShowHuds(
        rlvaCanShowHud = rlvaCanShowHud,
        cameraMode = camMode,
        showHudsInMouselook = showHudsInMouselook,
    )
    val activeQuotaAlert by host.landWatchdog.activeQuotaAlert.collectAsStateWithLifecycle()
    val activeTopBanner = if (showArPassthroughHud) {
        null
    } else {
        resolveActiveTopBanner(
            effectiveCanShowHuds = effectiveCanShowHuds,
            activeQuotaAlert = activeQuotaAlert,
        )
    }
    val activeTopBannerHeightDp = if (activeTopBanner != null && !effectiveOneHandedMode.isActive) {
        maxOf(with(density) { topBannerHeightPx.toDp() }, HUD_MIN_TOP_BANNER_HEIGHT)
    } else {
        0.dp
    }
    return WorldHudBaseMetrics(
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        foldableSafePanes = foldableSafePanes,
        isCompactPhone = isCompactPhone,
        isCompactHeight = isCompactHeight,
        isTabletViewport = isTabletViewport,
        isNarrowActionStack = isNarrowActionStack,
        isCompactMinimap = isCompactMinimap,
        viewportMaxHeight = maxHeight,
        extraHudPadH = extraHudPadH,
        extraHudPadTop = extraHudPadTop,
        extraHudPadBottom = extraHudPadBottom,
        extraHudEndClearance = extraHudEndClearance,
        chatBarMaxWidth = chatBarMaxWidth,
        isCompactChatBar = isCompactChatBar,
        joystickDiameter = joystickDiameter,
        dpadButtonSize = dpadButtonSize,
        movementButtonSize = computeScaledTouchTargetDp(scale = hudOverlayLayout.movementPadScale),
        movementSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.movementPadScale),
        topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.topEssentialsScale),
        topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.topEssentialsScale),
        actionChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.actionClusterScale),
        actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.actionClusterScale),
        chatBarMinHeight = chatBarMinHeight,
        effectiveOneHandedMode = effectiveOneHandedMode,
        bottomSlots = bottomSlots,
        pick = pick,
        banner = quickTouchBanner,
        dockedViewportHostActive = dockedViewportHostActive,
        dockedHostLayout = dockedHostLayout,
        dockedTrailingDrawerActive = dockedTrailingDrawerActive,
        trailingDrawerClearance = trailingDrawerClearance,
        topStartAvailableWidth = computeTopStartAvailableWidth(
            viewportWidthDp = maxWidth,
            topStartEndPadding = maxOf(topStartEndPadding, trailingDrawerClearance, sideToolbarReserves.rightReservedWidthDp),
            startPadding = maxOf(8.dp + extraHudPadH, sideToolbarReserves.leftReservedWidthDp),
            perfOverlayScale = hudOverlayLayout.perfOverlayScale,
        ),
        chatBarVisible = chatBarVisible,
        hudBottomClearance = hudBottomClearance,
        stackedHudBottomClearance = stackedHudBottomClearance,
        voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
        liveCaptionSupported = liveCaptionState.supported,
        showLiveCaptionsOverlay = showLiveCaptionsOverlay,
        anyBottomSheetExpanded = anyBottomSheetExpanded,
        protectedTopEndBounds = computeProtectedTopEndBounds(
            viewportWidthDp = maxWidth,
            measuredTopEndWidthDp = with(density) { topEndHudWidthPx.toDp() },
            measuredTopEndHeightDp = with(density) { topEndHudHeightPx.toDp() },
            extraHorizontalPadding = extraHudPadH,
            extraTopPadding = extraHudPadTop,
        ),
        unconsumedHudImeBottomInsetDp = 0.dp,
        showArPassthroughHud = showArPassthroughHud,
        hudTapMacros = hudTapMacros,
        hudMacroStripVisible = hudMacroStripVisible,
        active2dOrientation = active2dOrientation,
        defaultSlotOccupancy = defaultSlotOccupancy,
        effectiveCanShowHuds = effectiveCanShowHuds,
        activeQuotaAlert = activeQuotaAlert,
        activeTopBanner = activeTopBanner,
        activeTopBannerHeightDp = activeTopBannerHeightDp,
        containerOriginInWindow = hudContainerOriginInWindow,
        sideToolbarReserves = sideToolbarReserves,
    )
}

@Composable
private fun WorldScreenState.rememberWorldHudMacroAndDesktopState(
    base: WorldHudBaseMetrics,
    keypadActive: Boolean,
): WorldHudMacroAndDesktopState {
    val measuredMacroStripWidthDp = if (macroStripWidthPx > 0) with(density) { macroStripWidthPx.toDp() } else Dp.Unspecified
    val measuredMacroStripHeightDp = if (macroStripHeightPx > 0) with(density) { macroStripHeightPx.toDp() } else Dp.Unspecified
    val macroStripFallbackDimensions = resolveHudMacroStripFallbackDimensions(
        macroStripScale = hudOverlayLayout.macroStripScale,
    )
    val effectiveMacroStripHeightDp = resolveWorldInlineMacroStripHeightDp(
        measuredMacroStripHeightDp = measuredMacroStripHeightDp,
        macroStripScale = hudOverlayLayout.macroStripScale,
    )
    val dockedBottomSheetActive = base.dockedViewportHostActive && !base.dockedTrailingDrawerActive
    val buildFaceDropperVisible = buildFaceDropperActive && activeTool == ActiveWorldTool.BUILD_STUDIO
    val showMacroStripCandidate = shouldShowHudMacroStrip(
        zenMode = zenMode,
        anyOverlayOpen = anyOverlayOpen,
        hudLoupeActive = hudLoupeActive,
        hudMacroStripVisible = base.hudMacroStripVisible,
        hasMacros = base.hudTapMacros.isNotEmpty(),
        recordModeEnabled = hudMacroRecordModeEnabled,
        imeVisible = imeVisible,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        showArPassthroughHud = base.showArPassthroughHud,
        hasSelectedPick = base.pick != null,
        dockedBottomSheetActive = dockedBottomSheetActive,
        hasQuickTouchBanner = base.banner != null,
        buildFaceDropperActive = buildFaceDropperVisible,
    )
    val bottomCenterBandWidth = if (showMacroStripCandidate) {
        val macroWidth = if (measuredMacroStripWidthDp != Dp.Unspecified) {
            measuredMacroStripWidthDp
        } else {
            macroStripFallbackDimensions.widthDp
        }
        maxOf(HUD_STAND_BUTTON_WIDTH, macroWidth)
    } else {
        HUD_STAND_BUTTON_WIDTH
    }
    val showMovementPadForMode = shouldShowWorldMovementPadOverlay(
        showMovementPadSetting = hudVisibility.showMovementPad,
        keypadActive = keypadActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
    )
    val bottomCenterBandBottomPadding = resolveDockedBottomCenterBandBottomPadding(
        showMovementPad = showMovementPadForMode,
        showActionCluster = hudVisibility.showActionCluster,
        hudOverlayLayout = hudOverlayLayout,
        isNarrowActionStack = base.isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = base.bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameter = base.joystickDiameter,
        viewportWidthDp = base.maxWidth,
        viewportHeightDp = base.maxHeight,
        isCompactPhone = base.isCompactPhone,
        imeVisible = imeVisible,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = displayedHud != null && rlvaCanShowHud,
        hudAdjustActive = hudEditLayoutMode,
        actionChipMinHeight = base.actionChipMinHeight,
        hudBottomClearance = base.stackedHudBottomClearance,
        measuredMovementPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else Dp.Unspecified,
        measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
        measuredActionClusterWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else Dp.Unspecified,
        measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
        extraHudPadH = base.extraHudPadH,
        trailingDrawerClearance = base.trailingDrawerClearance,
        centerBandWidth = bottomCenterBandWidth,
        isOneHandedActive = base.effectiveOneHandedMode.isActive,
        measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
    )
    val macroStripBottomPadding = resolveHudMacroStripBottomPadding(
        bottomCenterBandBottomPadding = bottomCenterBandBottomPadding,
        isSeated = isSeated,
    )
    val macroStripTopClearance = if (base.activeTopBannerHeightDp > 0.dp) {
        hudTopClearance + base.activeTopBannerHeightDp + HUD_SLOT_VERTICAL_GUTTER
    } else {
        hudTopClearance
    }
    val hasCustomMacroStripPosition = !base.defaultSlotOccupancy.macroStripInDefaultSlot
    val hasMacroStripVerticalClearance = hasCustomMacroStripPosition ||
        hasHudMacroStripVerticalClearance(
            viewportHeightDp = base.maxHeight,
            topClearanceDp = macroStripTopClearance,
            macroStripBottomPaddingDp = macroStripBottomPadding,
            macroStripHeightDp = effectiveMacroStripHeightDp,
        )
    val showMacroStrip = shouldShowHudMacroStrip(
        zenMode = zenMode,
        anyOverlayOpen = anyOverlayOpen,
        hudLoupeActive = hudLoupeActive,
        hudMacroStripVisible = base.hudMacroStripVisible,
        hasMacros = base.hudTapMacros.isNotEmpty(),
        recordModeEnabled = hudMacroRecordModeEnabled,
        imeVisible = imeVisible,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        showArPassthroughHud = base.showArPassthroughHud,
        hasSelectedPick = base.pick != null,
        dockedBottomSheetActive = dockedBottomSheetActive,
        hasQuickTouchBanner = base.banner != null,
        buildFaceDropperActive = buildFaceDropperVisible,
        hasVerticalClearance = hasMacroStripVerticalClearance,
    )
    if (!showMacroStrip) {
        LaunchedEffect(showMacroStrip) {
            macroStripWidthPx = 0
            macroStripHeightPx = 0
        }
    }
    val macroStripObstacleBounds = if (base.defaultSlotOccupancy.isMacroStripOccupyingDefaultSlot(showMacroStrip)) {
        computeHudMacroStripBounds(
            viewportWidthDp = base.maxWidth,
            viewportHeightDp = base.maxHeight,
            bottomPaddingDp = macroStripBottomPadding,
            extraHudPadH = base.extraHudPadH,
            trailingDrawerClearance = base.trailingDrawerClearance,
            measuredWidthDp = measuredMacroStripWidthDp,
            measuredHeightDp = measuredMacroStripHeightDp,
            macroStripScale = hudOverlayLayout.macroStripScale,
        )
    } else {
        null
    }
    LaunchedEffect(desktopCameraHudVisible) {
        if (!desktopCameraHudVisible) {
            desktopCameraHudWidthPx = 0
            desktopCameraHudHeightPx = 0
        }
    }
    LaunchedEffect(hasDesktopTaskbar) {
        if (hasDesktopTaskbar) {
            desktopCameraHudTaskbarWidthPx = 0
            desktopCameraHudTaskbarHeightPx = 0
        }
    }
    LaunchedEffect(base.activeTopBanner) {
        if (base.activeTopBanner == null) {
            topBannerHeightPx = 0
        }
    }
    val minimapFontScale = currentEffectiveFontScale()
    val minimapLargeTypeEnabled = LocalLargeTypeEnabled.current
    val minimapDensityTokens = LocalLinkpointLook.current.densityTokens
    val minimapTopStripHeightDp = LookResolver
        .toolPanelChromeFor(LocalLinkpointLayout.current.navChrome)
        .topStripHeight
    val (desktopCameraHudPlacement, desktopCameraHudObstacles) = resolveDesktopCameraHudPlacementAndObstacles(
        maxWidth = base.maxWidth,
        maxHeight = base.maxHeight,
        viewportMaxHeight = base.viewportMaxHeight,
        isDesktopViewport = isDesktopHudViewport(viewportWidthDp = base.maxWidth, viewportHeightDp = base.maxHeight),
        isCompactPhone = base.isCompactPhone,
        isTabletViewport = base.isTabletViewport,
        isNarrowActionStack = base.isNarrowActionStack,
        joystickDiameter = base.joystickDiameter,
        bottomSlots = base.bottomSlots,
        extraHudPadH = base.extraHudPadH,
        extraHudPadBottom = base.extraHudPadBottom,
        dockedTrailingDrawerActive = base.dockedTrailingDrawerActive,
        trailingDrawerClearance = base.trailingDrawerClearance,
        hudBottomClearance = base.hudBottomClearance,
        anyBottomSheetExpanded = base.anyBottomSheetExpanded,
        showArPassthroughHud = base.showArPassthroughHud,
        activeTopBanner = base.activeTopBanner,
        keypadActive = keypadActive,
        fontScale = minimapFontScale,
        largeTypeEnabled = minimapLargeTypeEnabled,
        densityTokens = minimapDensityTokens,
        topStripHeightDp = minimapTopStripHeightDp,
        sideToolbarStartClearanceDp = base.sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearanceDp = base.sideToolbarReserves.rightReservedWidthDp,
        defaultSlotOccupancy = base.defaultSlotOccupancy,
    )
    return WorldHudMacroAndDesktopState(
        measuredMacroStripHeightDp = measuredMacroStripHeightDp,
        effectiveMacroStripHeightDp = effectiveMacroStripHeightDp,
        showMovementPadForMode = showMovementPadForMode,
        bottomCenterBandBottomPadding = bottomCenterBandBottomPadding,
        macroStripBottomPadding = macroStripBottomPadding,
        showMacroStrip = showMacroStrip,
        macroStripObstacleBounds = macroStripObstacleBounds,
        minimapFontScale = minimapFontScale,
        minimapLargeTypeEnabled = minimapLargeTypeEnabled,
        minimapDensityTokens = minimapDensityTokens,
        minimapTopStripHeightDp = minimapTopStripHeightDp,
        desktopCameraHudPlacement = desktopCameraHudPlacement,
        desktopCameraHudObstacles = desktopCameraHudObstacles,
    )
}

@Composable
private fun WorldScreenState.rememberWorldHudMinimapAndClusterState(
    base: WorldHudBaseMetrics,
    macroDesktop: WorldHudMacroAndDesktopState,
): WorldHudMinimapAndClusterState {
    val camFlyOnTrailingEdge = base.bottomSlots.camFlyHorizontalAlignment == Alignment.End
    val active2dOrientation = base.active2dOrientation
    val occupancy = base.defaultSlotOccupancy
    val bottomEndClusterAtBottomEnd = occupancy.isBottomEndClusterAtBottomEnd(camFlyOnTrailingEdge)
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val showHopItineraryHud = !zenMode &&
        !base.showArPassthroughHud &&
        !base.effectiveOneHandedMode.isActive &&
        !base.anyBottomSheetExpanded &&
        hudVisibility.showHopItinerary &&
        hopItineraryState.isHudVisible
    val hopItineraryInDefaultSlot = showHopItineraryHud && occupancy.hopItineraryInDefaultSlot
    val measuredHopItineraryHeightDp = (hud2dClusterSizesDp[Hud2dClusterId.HOP_ITINERARY]?.second ?: 0f).dp
    val perfLagStartPad = maxOf(8.dp + base.extraHudPadH, base.sideToolbarReserves.leftReservedWidthDp)
    val topEssentialsInDefaultSlot = occupancy.isTopEssentialsOccupyingDefaultSlot(
        showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
    )
    val effectiveDefaultTopEssentialsHeightDp = if (topEssentialsInDefaultSlot) {
        with(density) { topEssentialsHeightPx.toDp() }
    } else {
        0.dp
    }
    val perfLagBelowTopEnd = !base.effectiveOneHandedMode.isActive && shouldOffsetPerfLagBelowTopEnd(
        showTopEssentialsBar = topEssentialsInDefaultSlot,
        viewportWidthDp = base.maxWidth,
        topStartEndPadding = topStartEndPadding,
        startPadding = perfLagStartPad,
    )
    val perfLagEndPaddingDp = if (perfLagBelowTopEnd || base.effectiveOneHandedMode.isActive) {
        maxOf(8.dp + base.extraHudPadH, base.trailingDrawerClearance, base.sideToolbarReserves.rightReservedWidthDp)
    } else {
        maxOf(topStartEndPadding, base.sideToolbarReserves.rightReservedWidthDp)
    }
    val perfLagAvailableWidthDp = if (perfLagBelowTopEnd || base.effectiveOneHandedMode.isActive) {
        computeTopStartAvailableWidth(
            viewportWidthDp = base.maxWidth,
            topStartEndPadding = perfLagEndPaddingDp,
            startPadding = perfLagStartPad,
            perfOverlayScale = hudOverlayLayout.perfOverlayScale,
        )
    } else {
        base.topStartAvailableWidth
    }
    val perfLagCustom = !base.effectiveOneHandedMode.isActive &&
        hudOverlayLayout.clusterPositionFor(Hud2dClusterId.PERF_LAG, active2dOrientation) != null
    val perfLagInDefaultSlot = !zenMode &&
        !base.effectiveOneHandedMode.isActive &&
        occupancy.perfLagInDefaultSlot &&
        hudVisibility.showPerformanceOverlays &&
        (perfMonitorEnabled || showRenderStats || showLagMeter)
    val perfLagLeadingOcclusionWidthDp = if (perfLagInDefaultSlot) {
        perfLagStartPad + perfLagAvailableWidthDp + HUD_SLOT_HORIZONTAL_GUTTER
    } else {
        0.dp
    }
    val hasWornHud = displayedHud != null && rlvaCanShowHud
    val topBannerActiveInDefaultSlot = base.activeTopBanner != null && !base.effectiveOneHandedMode.isActive
    val minimapClearance = computeMinimapAndBannerClearance(
        viewportWidthDp = base.maxWidth,
        viewportMaxHeightDp = base.viewportMaxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = base.hudBottomClearance,
        measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
        isCompactPhone = base.isCompactPhone,
        bannerActive = topBannerActiveInDefaultSlot,
        camFlyOnTrailingEdge = camFlyOnTrailingEdge,
        measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
        measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
        isNarrowActionStack = base.isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = base.bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = base.joystickDiameter,
        zenMode = zenMode,
        imeVisible = imeVisible,
        minimapScale = hudOverlayLayout.minimapScale,
        extraHorizontalInsetDp = base.extraHudPadH,
        minimapVisible = occupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible),
        minimapPanned = miniMapState.isPanned,
        anyBottomSheetExpanded = base.anyBottomSheetExpanded,
        trailingDrawerClearance = base.trailingDrawerClearance,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        desktopCameraHudVisible = occupancy.isDesktopCameraHudOccupyingDefaultSlot(desktopCameraHudVisible),
        measuredDesktopCameraHudHeight = with(density) { desktopCameraHudHeightPx.toDp() },
        extraBottomInsetDp = base.extraHudPadBottom,
        bottomEndClusterAtBottomEnd = bottomEndClusterAtBottomEnd,
        hasDesktopTaskbar = hasDesktopTaskbar,
        measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
        oneHandedUtilityRailVisible = shouldShowOneHandedUtilityRail(
            isOneHandedActive = base.effectiveOneHandedMode.isActive,
            imeVisible = imeVisible,
        ),
        topSafePaneWidthDp = if (base.foldableSafePanes.isBookConstrained) base.foldableSafePanes.topPaneWidthDp else Dp.Unspecified,
        hopItineraryInDefaultSlot = hopItineraryInDefaultSlot,
        measuredHopItineraryHeight = measuredHopItineraryHeightDp,
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
        fontScale = macroDesktop.minimapFontScale,
        largeTypeEnabled = macroDesktop.minimapLargeTypeEnabled,
        densityTokens = macroDesktop.minimapDensityTokens,
        leadingOcclusionWidthDp = perfLagLeadingOcclusionWidthDp,
        topStripHeightDp = macroDesktop.minimapTopStripHeightDp,
        sideToolbarStartClearanceDp = base.sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearanceDp = base.sideToolbarReserves.rightReservedWidthDp,
        movementPadScale = hudOverlayLayout.movementPadScale,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
    )
    val perfLagTopOffsetDp = if (base.effectiveOneHandedMode.isActive) {
        8.dp + base.extraHudPadTop
    } else {
        computePerfLagTopOffsetDp(
            showTopEssentialsBar = topEssentialsInDefaultSlot,
            measuredTopEssentialsHeightDp = effectiveDefaultTopEssentialsHeightDp,
            measuredTopEndHeightDp = with(density) { topEndHudHeightPx.toDp() },
            viewportWidthDp = base.maxWidth,
            topStartEndPadding = topStartEndPadding,
            startPadding = perfLagStartPad,
            extraHudPadTop = base.extraHudPadTop,
            clearTopCenterStack = perfLagInDefaultSlot && !minimapClearance.topBannerLayout.leadingClearedHorizontally,
            hudTopClearanceDp = if (zenMode) computeHudTopClearance(0.dp) else hudTopClearance,
            bannerActive = topBannerActiveInDefaultSlot,
            measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp() },
            hopItineraryActive = hopItineraryInDefaultSlot,
            measuredHopItineraryHeightDp = measuredHopItineraryHeightDp,
        )
    }
    val perfLagMaxHeightDp = computePerfOverlayMaxHeightDp(
        viewportHeightDp = base.maxHeight,
        topOffsetDp = if (perfLagCustom) 8.dp + base.extraHudPadTop else perfLagTopOffsetDp,
        bottomClearanceDp = base.hudBottomClearance,
    )
    val perfLagLayout = PerfLagClusterLayout(
        startPaddingDp = perfLagStartPad,
        topOffsetDp = perfLagTopOffsetDp,
        endPaddingDp = perfLagEndPaddingDp,
        availableWidthDp = perfLagAvailableWidthDp,
        maxHeightDp = perfLagMaxHeightDp,
    )
    val activeHopItinerary = hopItineraryState.activeItinerary
    val showHopItineraryContent = showHopItineraryHud && activeHopItinerary != null
    val allowSecondaryEditPlaceholders = hud2dEditLayoutMode &&
        !zenMode &&
        !base.effectiveOneHandedMode.isActive &&
        activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT
    val placement = macroDesktop.desktopCameraHudPlacement
    val showDesktopCameraHudContent = placement != null &&
        desktopCameraHudVisible &&
        !base.showArPassthroughHud &&
        !base.effectiveOneHandedMode.isActive
    val showMacroStripContent = macroDesktop.showMacroStrip && !base.effectiveOneHandedMode.isActive
    val desktopTaskbarOnlyObstacles = if (placement != null && !hasDesktopTaskbar && !hud2dEditLayoutMode) {
        val fallback = resolveDesktopCameraHudScaledFallbackDimensions(desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale)
        computeDesktopCameraHudObstacleRects(
            viewportWidthDp = base.maxWidth,
            viewportHeightDp = base.maxHeight,
            placement = placement,
            desktopCameraHudVisible = false,
            panelWidthDp = fallback.panelWidthDp,
            panelHeightDp = fallback.panelHeightDp,
            taskbarWidthDp = with(density) { desktopCameraHudTaskbarWidthPx.toDp() }.let { if (it > 0.dp) it else fallback.taskbarToggleWidthDp },
            taskbarHeightDp = with(density) { desktopCameraHudTaskbarHeightPx.toDp() }.let { if (it > 0.dp) it else fallback.taskbarToggleHeightDp },
            hasDesktopTaskbar = false,
        )
    } else {
        emptyList()
    }
    return WorldHudMinimapAndClusterState(
        hopItineraryState = hopItineraryState,
        activeHopItinerary = activeHopItinerary,
        minimapClearance = minimapClearance,
        perfLagTopOffsetDp = perfLagTopOffsetDp,
        perfLagEndPaddingDp = perfLagEndPaddingDp,
        perfLagLayout = perfLagLayout,
        showHopItineraryContent = showHopItineraryContent,
        mountHopItineraryCluster = showHopItineraryContent || allowSecondaryEditPlaceholders,
        showDesktopCameraHudContent = showDesktopCameraHudContent,
        mountDesktopCameraHudCluster = showDesktopCameraHudContent || (allowSecondaryEditPlaceholders && placement != null),
        showMacroStripContent = showMacroStripContent,
        mountMacroStripCluster = showMacroStripContent || shouldShowHudMacroStripPlaceholder(
            zenMode = zenMode,
            imeVisible = imeVisible,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            effectiveOneHandedMode = base.effectiveOneHandedMode,
            activeToolPresentationMode = activeTool.presentationMode,
        ),
        desktopTaskbarOnlyObstacles = desktopTaskbarOnlyObstacles,
    )
}

@Composable
private fun WorldScreenState.rememberWorldHudLayoutMetrics(
    base: WorldHudBaseMetrics,
    macroDesktop: WorldHudMacroAndDesktopState,
    minimapClusters: WorldHudMinimapAndClusterState,
    keypadActive: Boolean,
): WorldHudLayoutMetrics {
    val inlineSubViewLayout = rememberWorldInlineSubViewLayout(
        base = base,
        macroDesktop = macroDesktop,
        minimapClusters = minimapClusters,
    )
    val extraFixedObstacles = if (inlineSubViewLayout.obstacleBounds != null) {
        minimapClusters.desktopTaskbarOnlyObstacles + inlineSubViewLayout.obstacleBounds
    } else {
        minimapClusters.desktopTaskbarOnlyObstacles
    }
    val active2dClusterLayout = solveActive2dClusterLayout(
        viewportWidthDp = base.maxWidth,
        viewportHeightDp = base.maxHeight,
        anyBottomSheetExpanded = base.anyBottomSheetExpanded,
        dockedTrailingDrawerActive = base.dockedTrailingDrawerActive,
        chatBarVisible = base.chatBarVisible,
        liveCaptionHeightPx = 0,
        protectedTopEndBounds = base.protectedTopEndBounds,
        trailingDrawerClearance = base.trailingDrawerClearance,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        imeBottomInsetDp = base.unconsumedHudImeBottomInsetDp,
        activeTopBanner = base.activeTopBanner,
        topBannerLayout = minimapClusters.minimapClearance.topBannerLayout,
        perfLagTopOffsetDp = minimapClusters.perfLagTopOffsetDp,
        perfLagEndPaddingDp = minimapClusters.perfLagEndPaddingDp,
        minimapTopClearanceDp = minimapClusters.minimapClearance.minimapTopClearance,
        hudBottomClearanceDp = base.hudBottomClearance,
        extraHudPadH = base.extraHudPadH,
        extraHudPadTop = base.extraHudPadTop,
        extraHudPadBottom = base.extraHudPadBottom,
        macroStripObstacleBounds = null,
        extraFixedObstacles = extraFixedObstacles,
        keypadActive = keypadActive,
        desktopCameraHudActive = minimapClusters.showDesktopCameraHudContent,
        macroStripActive = minimapClusters.showMacroStripContent,
        voiceCaptionsActive = base.showLiveCaptionsOverlay,
        hopItineraryActive = minimapClusters.showHopItineraryContent,
        desktopCameraHudEditEligible = macroDesktop.desktopCameraHudPlacement != null,
        voiceCaptionsSupported = base.liveCaptionSupported,
        voiceCaptionsBottomLayout = base.voiceCaptionsBottomLayout,
        sideToolbarRailObstacles = base.sideToolbarReserves.activeRailObstacleRects,
        sideToolbarStartClearanceDp = base.sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearanceDp = base.sideToolbarReserves.rightReservedWidthDp,
    )
    val oneHandedLayout = if (base.effectiveOneHandedMode.isActive) {
        WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = base.maxWidth.value,
            viewportHeightDp = base.maxHeight.value,
            layoutSettings = hudOverlayLayout,
            posture = LocalWindowPosture.current,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            useDpad = movementControlStyle == MovementControlStyle.DPAD,
            isSeated = isSeated,
            isGroundSitting = isGroundSitting,
            isFlying = isFlying,
            hasWornHud = displayedHud != null && rlvaCanShowHud,
            hudAdjustActive = hudEditLayoutMode,
            chatBarVisible = base.chatBarVisible,
            bannerActive = base.activeTopBanner != null,
            bannerHeightDp = with(density) { topBannerHeightPx.toDp() }.value.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value),
            mcpKillSwitchVisible = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged,
            zenMode = zenMode,
            showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
            releaseKeysVisible = shouldShowReleaseKeysChip(scriptControls),
            systemTopInsetDp = hudTopClearance.value,
            systemBottomInsetDp = 0f,
        )
    } else {
        null
    }
    return WorldHudLayoutMetrics(
        maxWidth = base.maxWidth,
        maxHeight = base.maxHeight,
        isCompactPhone = base.isCompactPhone,
        isCompactHeight = base.isCompactHeight,
        isTabletViewport = base.isTabletViewport,
        isNarrowActionStack = base.isNarrowActionStack,
        isCompactMinimap = base.isCompactMinimap,
        isCompactChatBar = base.isCompactChatBar,
        viewportMaxHeight = base.viewportMaxHeight,
        joystickDiameter = base.joystickDiameter,
        dpadButtonSize = base.dpadButtonSize,
        movementButtonSize = base.movementButtonSize,
        movementSpacing = base.movementSpacing,
        topEssentialsChipMinHeight = base.topEssentialsChipMinHeight,
        topEssentialsSpacing = base.topEssentialsSpacing,
        actionChipMinHeight = base.actionChipMinHeight,
        actionSpacing = base.actionSpacing,
        chatBarMaxWidth = base.chatBarMaxWidth,
        chatBarMinHeight = base.chatBarMinHeight,
        minimapScale = hudOverlayLayout.minimapScale,
        bottomSlots = base.bottomSlots,
        pick = base.pick,
        banner = base.banner,
        extraHudPadH = base.extraHudPadH,
        extraHudPadTop = base.extraHudPadTop,
        extraHudPadBottom = base.extraHudPadBottom,
        dockedViewportHostActive = base.dockedViewportHostActive,
        dockedHostLayout = base.dockedHostLayout,
        dockedTrailingDrawerActive = base.dockedTrailingDrawerActive,
        trailingDrawerClearance = base.trailingDrawerClearance,
        topStartAvailableWidth = base.topStartAvailableWidth,
        chatBarVisible = base.chatBarVisible,
        hudBottomClearance = base.hudBottomClearance,
        bottomCenterClearance = base.stackedHudBottomClearance,
        anyBottomSheetExpanded = base.anyBottomSheetExpanded,
        showArPassthroughHud = base.showArPassthroughHud,
        protectedTopEndBounds = base.protectedTopEndBounds,
        imeBottomInsetDp = base.unconsumedHudImeBottomInsetDp,
        minimapClearance = minimapClusters.minimapClearance,
        resolved2dClusterPlacements = active2dClusterLayout.placements,
        hud2dDragPreviewContext = active2dClusterLayout.previewContext,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        oneHandedLayout = oneHandedLayout,
        bottomCenterBandBottomPadding = macroDesktop.bottomCenterBandBottomPadding,
        showMacroStrip = macroDesktop.showMacroStrip,
        hudTapMacros = base.hudTapMacros,
        activeTopBannerHeightDp = base.activeTopBannerHeightDp,
        foldableSafePanes = base.foldableSafePanes,
        inlineSubViewLayout = inlineSubViewLayout,
        voiceCaptionsBottomLayout = base.voiceCaptionsBottomLayout,
        perfLagLayout = minimapClusters.perfLagLayout,
        sideToolbarStartClearance = base.sideToolbarReserves.leftReservedWidthDp,
        sideToolbarEndClearance = base.sideToolbarReserves.rightReservedWidthDp,
        sideToolbarReserves = base.sideToolbarReserves,
        active2dOrientation = base.active2dOrientation,
        defaultSlotOccupancy = base.defaultSlotOccupancy,
    )
}

@Composable
private fun WorldScreenState.rememberWorldInlineSubViewLayout(
    base: WorldHudBaseMetrics,
    macroDesktop: WorldHudMacroAndDesktopState,
    minimapClusters: WorldHudMinimapAndClusterState,
): WorldInlineSubViewLayout {
    val baseInlineBottomPadding = resolveDockedBottomCenterBandBottomPadding(
        showMovementPad = macroDesktop.showMovementPadForMode,
        showActionCluster = hudVisibility.showActionCluster,
        hudOverlayLayout = hudOverlayLayout,
        isNarrowActionStack = base.isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = base.bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameter = base.joystickDiameter,
        viewportWidthDp = base.maxWidth,
        viewportHeightDp = base.maxHeight,
        isCompactPhone = base.isCompactPhone,
        imeVisible = imeVisible,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = displayedHud != null && rlvaCanShowHud,
        hudAdjustActive = hudEditLayoutMode,
        actionChipMinHeight = base.actionChipMinHeight,
        hudBottomClearance = base.stackedHudBottomClearance,
        measuredMovementPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else Dp.Unspecified,
        measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
        measuredActionClusterWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else Dp.Unspecified,
        measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
        extraHudPadH = base.extraHudPadH,
        trailingDrawerClearance = base.trailingDrawerClearance,
        centerBandWidth = resolveWorldInlineStripMaxWidthDp(hudOverlayLayout.actionClusterScale),
        isOneHandedActive = base.effectiveOneHandedMode.isActive,
        measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
    )
    val inlineHudScale = hudOverlayLayout.actionClusterScale
    val inlineFontScale = macroDesktop.minimapFontScale
    val inlineLargeTypeEnabled = macroDesktop.minimapLargeTypeEnabled
    val effectiveInlineViewportHeight = resolveWorldInlineEffectiveViewportHeightDp(
        viewportHeightDp = base.maxHeight,
        foldableSafePanes = base.foldableSafePanes,
    )
    val maxSafeInlineBottomPadding = (
        effectiveInlineViewportHeight - resolveWorldInlineSafeBottomReserveDp(
            hudScale = inlineHudScale,
            fontScale = inlineFontScale,
            largeTypeEnabled = inlineLargeTypeEnabled,
        )
        ).coerceAtLeast(0.dp)
    val macroStripInDefaultSlot = base.defaultSlotOccupancy.isMacroStripOccupyingDefaultSlot(macroDesktop.showMacroStrip)
    val inlineBottomPadding = resolveWorldInlineSubViewBottomPadding(
        baseBottomCenterPadding = baseInlineBottomPadding,
        isSeated = isSeated,
        hudMacroStripVisible = macroStripInDefaultSlot,
        macroStripBottomPadding = macroDesktop.macroStripBottomPadding,
        macroStripHeight = macroDesktop.effectiveMacroStripHeightDp,
    ).coerceAtMost(maxSafeInlineBottomPadding)
    val effectiveInlineTopClearance = resolveWorldInlineTopClearance(
        hudTopClearance = hudTopClearance,
        minimapTopClearance = minimapClusters.minimapClearance.minimapTopClearance,
        activeTopBannerHeightDp = base.activeTopBannerHeightDp,
        minimapVisible = base.defaultSlotOccupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible),
        minimapHeightDp = minimapClusters.minimapClearance.minimapBudget.totalHeightDp,
    )
    val availableInlineVerticalClearance = computeWorldInlineAvailableVerticalClearance(
        viewportHeightDp = effectiveInlineViewportHeight,
        topClearanceDp = resolveWorldInlineEffectiveTopClearanceDp(
            topClearanceDp = effectiveInlineTopClearance,
            foldableSafePanes = base.foldableSafePanes,
        ),
        inlineBottomPaddingDp = inlineBottomPadding,
    )
    val hasInlineVerticalClearance = hasWorldInlineOverlayVerticalClearance(
        availableVerticalClearanceDp = availableInlineVerticalClearance,
        hudScale = inlineHudScale,
        fontScale = inlineFontScale,
        largeTypeEnabled = inlineLargeTypeEnabled,
    )
    val inlineGfxStripMode = resolveWorldInlineGfxStripMode(
        availableVerticalClearanceDp = availableInlineVerticalClearance,
        hudScale = inlineHudScale,
        fontScale = inlineFontScale,
        largeTypeEnabled = inlineLargeTypeEnabled,
    )
    val showInlineSubViewOverlay = !isCompactWorldOverlayViewport(base.maxWidth, base.maxHeight) &&
        shouldShowWorldInlineSubViewOverlay(
            showInlineCamGfxOverlay = hudVisibility.showInlineCamGfxOverlay,
            zenMode = zenMode,
            isInPip = isInPip,
            imeVisible = imeVisible,
            anyOverlayOpen = anyOverlayOpen,
            dockedViewportHostActive = base.dockedViewportHostActive,
            hasSelectedPick = base.pick != null,
            hasQuickTouchBanner = base.banner != null,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            isOneHandedActive = base.effectiveOneHandedMode.isActive,
            hudMacroStripVisible = macroStripInDefaultSlot,
            hasMacroStripClearance = hasInlineVerticalClearance,
            hasVerticalClearance = hasInlineVerticalClearance,
        )
    if (!showInlineSubViewOverlay) {
        LaunchedEffect(showInlineSubViewOverlay) {
            inlineSubViewWidthPx = 0
            inlineSubViewHeightPx = 0
        }
    }
    val inlineSubViewObstacleBounds = if (showInlineSubViewOverlay) {
        val inlineStartPad = LocalLinkpointDensity.current.screenPadding + base.extraHudPadH
        val inlineEndPad = if (base.foldableSafePanes.isBookConstrained) {
            inlineStartPad
        } else {
            maxOf(inlineStartPad, base.trailingDrawerClearance)
        }
        val panes = base.foldableSafePanes
        computeWorldInlineSubViewBounds(
            viewportWidthDp = if (panes.isConstrained) panes.bottomPaneWidthDp else base.maxWidth,
            viewportHeightDp = if (panes.isConstrained) panes.bottomPaneHeightDp else base.maxHeight,
            bottomPaddingDp = inlineBottomPadding,
            worldSubView = worldSubView,
            gfxStripMode = inlineGfxStripMode,
            startPaddingDp = inlineStartPad,
            endPaddingDp = inlineEndPad,
            measuredWidthDp = if (inlineSubViewWidthPx > 0) with(density) { inlineSubViewWidthPx.toDp() } else Dp.Unspecified,
            measuredHeightDp = if (inlineSubViewHeightPx > 0) with(density) { inlineSubViewHeightPx.toDp() } else Dp.Unspecified,
            paneLeftDp = if (panes.isConstrained) with(density) { panes.bottomSafePanePx.leftPx.toDp() } else 0.dp,
            paneTopDp = if (panes.isConstrained) panes.bottomPaneTopDp else 0.dp,
            hudScale = inlineHudScale,
            fontScale = inlineFontScale,
            largeTypeEnabled = inlineLargeTypeEnabled,
        )
    } else {
        null
    }
    return WorldInlineSubViewLayout(
        visible = showInlineSubViewOverlay,
        inlineBottomPadding = inlineBottomPadding,
        effectiveInlineTopClearance = effectiveInlineTopClearance,
        availableVerticalClearance = availableInlineVerticalClearance,
        gfxStripMode = inlineGfxStripMode,
        obstacleBounds = inlineSubViewObstacleBounds,
    )
}

@Composable
private fun WorldScreenState.WorldArOrStandardHudContent(
    boxScope: BoxScope,
    state: WorldHudOverlayResolvedState,
    keypadActive: Boolean,
) {
    val radarSuppressed = resolveSoundRadarOverlaySuppressed(
        zenMode = zenMode,
        capturing360 = capturing360,
        dockedViewportHostActive = state.base.dockedViewportHostActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        showArPassthroughHud = state.base.showArPassthroughHud,
        imeVisible = imeVisible,
        anyOverlayOpen = anyOverlayOpen,
    )
    LaunchedEffect(host.soundController, radarSuppressed, effectiveShowEdgeVoiceCaptionPills) {
        host.soundController.setRadarOverlaySuppressed(radarSuppressed)
        host.soundController.setVoiceCaptionRadarActive(effectiveShowEdgeVoiceCaptionPills)
    }
    if (state.base.showArPassthroughHud) {
        WorldArPassthroughHudSlot()
    } else {
        WorldStandardRadarAndHudSlot(
            boxScope = boxScope,
            state = state,
            radarSuppressed = radarSuppressed,
            keypadActive = keypadActive,
        )
    }
}

@Composable
private fun WorldScreenState.WorldArPassthroughHudSlot() {
    val videoState = renderer.videoRecordingState.collectAsStateWithLifecycle().value
    WorldCameraPassthroughOverlay(
        state = cameraPassthroughState,
        notice = cameraPassthroughNotice,
        captureMode = phototoolsCaptureMode,
        videoRecordingSupported = renderer.supportsViewportVideoRecording,
        isVideoRecording = videoState.isRecording,
        isCapturingPhoto = capturingPhoto,
        onExitPassthrough = ::exitCameraPassthrough,
        onResetAnchor = ::resetArCoreAnchor,
        onRecenter = ::recenterCameraPassthrough,
        onToggleLiveLightMatch = ::toggleLiveLightMatch,
        onToggleLens = ::toggleCameraPassthroughLens,
        onOpenPhototools = { activeTool = ActiveWorldTool.PHOTOTOOLS },
        onSelectCaptureMode = { nextMode ->
            val liveVideoState = renderer.videoRecordingState.value
            if (!videoState.isRecording && !videoState.isBusy) {
                phototoolsCaptureMode = resolveArPassthroughCaptureMode(
                    currentMode = phototoolsCaptureMode,
                    requestedMode = nextMode,
                    videoState = liveVideoState,
                )
            }
        },
        onShutterClick = ::triggerArPassthroughShutter,
        captureStatus = captureStatus,
        isVideoBusy = videoState.isBusy,
        videoElapsedMs = videoState.elapsedMs,
    )
}

@Composable
private fun WorldScreenState.WorldStandardRadarAndHudSlot(
    boxScope: BoxScope,
    state: WorldHudOverlayResolvedState,
    radarSuppressed: Boolean,
    keypadActive: Boolean,
) {
    val soundRadarVisible = !radarSuppressed &&
        (
            audioSettings.isSoundRadarActive ||
                effectiveShowEdgeVoiceCaptionPills ||
                (hud2dEditLayoutMode && hudVisibility.showSoundRadar)
            )
    val windowPosture = LocalWindowPosture.current
    val soundRadarObstacles = if (soundRadarVisible) {
        resolveSoundRadarObstacleRects(
            state = state,
            keypadActive = keypadActive,
            windowPosture = windowPosture,
        )
    } else {
        emptyList()
    }
    SoundRadarOverlay(
        blipsFlow = host.soundController.radarBlips,
        visible = soundRadarVisible,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = state.base.stackedHudBottomClearance,
        extraHudPadH = state.base.extraHudPadH,
        trailingDrawerClearance = state.base.trailingDrawerClearance,
        projectedWorldLabelsFlow = renderer.projectedWorldLabels,
        showRadarRing = audioSettings.isSoundRadarActive || (hud2dEditLayoutMode && hudVisibility.showSoundRadar),
        showEdgeVoiceCaptionPills = effectiveShowEdgeVoiceCaptionPills,
        allowVoiceSpeakerNames = allowAvatarNames && !privacyShield.isActive,
        allowVoiceCaptions = rlvaCanReceiveChat && !privacyShield.isActive,
        obstacleRects = soundRadarObstacles,
        scale = hudOverlayLayout.soundRadarScale,
        editPreviewMode = hud2dEditLayoutMode,
        sourceOverridesFlow = host.soundController.sourceOverrides,
        onSetSourceGain = host.soundController::setSourceGain,
        onToggleSessionMute = { sourceKey ->
            val _ = host.soundController.toggleSessionMute(sourceKey)
        },
        onOpenMixer = {
            host.openSoundTargetKey.value = SOUND_LOCAL_3D_PANEL_KEY
            onOpenMoreDestination(MoreScreen.SOUND.name)
        },
    )
    WorldHudTopOverlay(
        boxScope = boxScope,
        metrics = state.metrics,
        effectiveCanShowHuds = state.base.effectiveCanShowHuds,
        activeTopBanner = state.base.activeTopBanner,
        activeQuotaAlert = state.base.activeQuotaAlert,
    )
    with(boxScope) {
        WorldViewportFocusModeHintSlot(
            isTouchMode = inputModeManager.inputMode == InputMode.Touch,
            zenMode = zenMode,
            anyOverlayOpen = anyOverlayOpen,
            activeTopBanner = state.base.activeTopBanner,
            hudFocused = composeHudFocused,
            hudTopClearance = hudTopClearance,
        )
    }
    WorldHudBottomControlsOverlay(boxScope = boxScope, metrics = state.metrics)
    pendingMacroDraftHit?.let { draftHit ->
        val hudOptionLabel = wornHuds.firstOrNull { it.localId == draftHit.hudRootId }?.label.orEmpty()
        val defaultLabel = remember(draftHit, hudOptionLabel) {
            val childObj = host.session.scene.get(draftHit.pick.localId)
            childObj?.fullId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: hudOptionLabel
        }
        HudTapMacroNameDialog(
            title = stringResource(R.string.world_hud_macro_pin_title),
            initialLabel = defaultLabel,
            hudLabel = hudOptionLabel.ifBlank { defaultLabel },
            confirmLabel = stringResource(R.string.world_hud_macro_save_button),
            onConfirm = { label -> savePendingHudMacro(label) },
            onDismiss = { pendingMacroDraftHit = null },
            modifier = Modifier.worldTextInputFocus(host.worldInput),
        )
    }
}

private fun WorldScreenState.resolveSoundRadarObstacleRects(
    state: WorldHudOverlayResolvedState,
    keypadActive: Boolean,
    windowPosture: WindowPostureState = WindowPostureState.FLAT,
): List<HudRect> {
    val base = state.base
    val macroDesktop = state.macroDesktop
    val minimapClusters = state.minimapClusters
    val hasWornHud = displayedHud != null && rlvaCanShowHud
    val (fallbackPadW, fallbackPadH) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = base.isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = base.bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = base.joystickDiameter,
        isTabletViewport = base.isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val effectivePadW = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp().value } else fallbackPadW.value
    val effectivePadH = if (movementPadHeightPx > 0) with(density) { movementPadHeightPx.toDp().value } else fallbackPadH.value
    val fallbackActionW = computeActionClusterFallbackWidthDp(
        compactActionRows = base.isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    ).value
    val fallbackActionH = computeActionClusterFallbackHeightDp(
        compactActionRows = base.isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    ).value
    val effectiveActionW = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp().value } else fallbackActionW
    val effectiveActionH = if (actionClusterHeightPx > 0) with(density) { actionClusterHeightPx.toDp().value } else fallbackActionH
    val radarTopBannerBounds = if (base.activeTopBanner != null && !base.effectiveOneHandedMode.isActive) {
        computeTopBannerBounds(
            viewportWidthDp = base.maxWidth,
            hudTopClearance = hudTopClearance,
            topBannerLayout = minimapClusters.minimapClearance.topBannerLayout,
            measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
        )
    } else {
        null
    }
    val radarMinimapBounds = if (
        base.defaultSlotOccupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible) &&
        !base.anyBottomSheetExpanded &&
        !base.effectiveOneHandedMode.isActive
    ) {
        computeDefaultMinimapBounds(
            viewportWidthDp = base.maxWidth,
            viewportHeightDp = base.maxHeight,
            minimapTopClearance = minimapClusters.minimapClearance.minimapTopClearance,
            minimapBudget = minimapClusters.minimapClearance.minimapBudget,
            extraHorizontalInsetDp = base.extraHudPadH,
            sideToolbarEndClearanceDp = base.sideToolbarReserves.rightReservedWidthDp,
        )
    } else {
        null
    }
    val perfLagMeasured = hud2dClusterSizesDp[Hud2dClusterId.PERF_LAG]
    val hingeObstacleBounds = resolveSoundRadarHingeObstacleRect(
        posture = windowPosture,
        viewportWidthDp = base.maxWidth.value,
        viewportHeightDp = base.maxHeight.value,
        density = density.density,
        containerOriginXPx = base.containerOriginInWindow.x.toFloat(),
        containerOriginYPx = base.containerOriginInWindow.y.toFloat(),
    )
    return collectSoundRadarHudObstacles(
        viewportWidthDp = base.maxWidth.value,
        viewportHeightDp = base.maxHeight.value,
        thumbstickPlacement = thumbstickPlacement,
        effectiveOneHandedMode = base.effectiveOneHandedMode,
        resolved2dClusterPlacements = state.metrics.resolved2dClusterPlacements,
        topBannerBounds = radarTopBannerBounds,
        minimapBounds = radarMinimapBounds,
        movementPadVisible = shouldReserveMovementPadCluster(
            showMovementPadSetting = hudVisibility.showMovementPad,
            keypadActive = keypadActive,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
        ),
        movementPadSizeDp = effectivePadW to effectivePadH,
        actionClusterVisible = hudVisibility.showActionCluster,
        actionClusterSizeDp = effectiveActionW to effectiveActionH,
        perfLagVisible = hudVisibility.showPerformanceOverlays && (perfMonitorEnabled || showRenderStats || showLagMeter),
        perfLagSizeDp = perfLagMeasured ?: (0f to 0f),
        oneHandedGeometry = state.metrics.oneHandedLayout,
        macroStripBounds = macroDesktop.macroStripObstacleBounds,
        desktopCameraHudObstacles = macroDesktop.desktopCameraHudObstacles,
        desktopTaskbarToggleObstacles = minimapClusters.desktopTaskbarOnlyObstacles,
        topStartEndPaddingDp = topStartEndPadding.value,
        perfLagTopOffsetDp = minimapClusters.perfLagTopOffsetDp.value,
        perfLagEndPaddingDp = minimapClusters.perfLagEndPaddingDp.value,
        minimapTopClearanceDp = minimapClusters.minimapClearance.minimapTopClearance.value,
        hudBottomClearanceDp = base.hudBottomClearance.value,
        extraHudPadHDp = base.extraHudPadH.value,
        extraHudPadTopDp = base.extraHudPadTop.value,
        extraHudPadBottomDp = base.extraHudPadBottom.value,
        trailingDrawerClearanceDp = base.trailingDrawerClearance.value,
        hingeObstacleBounds = hingeObstacleBounds,
        sideToolbarRailObstacles = base.sideToolbarReserves.activeRailObstacleRects,
        sideToolbarStartClearanceDp = base.sideToolbarReserves.leftReservedWidthDp.value,
        sideToolbarEndClearanceDp = base.sideToolbarReserves.rightReservedWidthDp.value,
    )
}

@Composable
private fun WorldScreenState.WorldHopItineraryClusterSlot(
    boxScope: BoxScope,
    state: WorldHudOverlayResolvedState,
) {
    if (!state.minimapClusters.mountHopItineraryCluster) return
    val base = state.base
    val minimapClusters = state.minimapClusters
    val hopItineraryTopPadding = computeHopItineraryTopClearance(
        hudTopClearance = hudTopClearance,
        bannerActive = base.activeTopBanner != null,
        measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
    )
    val hopItineraryBaseStartPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
    val hopItineraryStartPadding = maxOf(
        hopItineraryBaseStartPadding,
        minimapClusters.minimapClearance.topBannerLayout.startPaddingDp,
    )
    val hopItineraryEndPadding = maxOf(
        hopItineraryBaseStartPadding,
        minimapClusters.minimapClearance.topBannerLayout.endPaddingDp,
        base.trailingDrawerClearance,
    )
    WorldHud2dClusterSlot(
        boxScope = boxScope,
        metrics = state.metrics,
        clusterId = Hud2dClusterId.HOP_ITINERARY,
        defaultAlignment = Alignment.TopCenter,
        hingeSafeVerticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
        hingePaneTestTag = "world_hop_itinerary_hinge_pane",
        defaultModeModifierProvider = { overlayMetrics ->
            val isBookConstrained = overlayMetrics.isConstrained &&
                overlayMetrics.postureKind == DevicePostureKind.BOOK
            val startPadding = if (isBookConstrained) {
                hopItineraryBaseStartPadding
            } else {
                hopItineraryStartPadding
            }
            val endPadding = if (isBookConstrained) {
                hopItineraryBaseStartPadding
            } else {
                hopItineraryEndPadding
            }
            Modifier.padding(
                top = hopItineraryTopPadding,
                start = startPadding,
                end = endPadding,
            )
        },
    ) { overlayMetrics ->
        val activeHopItinerary = minimapClusters.activeHopItinerary
        if (minimapClusters.showHopItineraryContent && activeHopItinerary != null) {
            val isBookConstrained = overlayMetrics.isConstrained &&
                overlayMetrics.postureKind == DevicePostureKind.BOOK
            val effectiveMaxWidth = if (isBookConstrained) {
                minOf(
                    minimapClusters.minimapClearance.topBannerLayout.maxWidthDp,
                    (overlayMetrics.paneWidthDp - hopItineraryBaseStartPadding * 2).coerceAtLeast(0.dp),
                )
            } else {
                minimapClusters.minimapClearance.topBannerLayout.maxWidthDp
            }
            HopItineraryHudPill(
                itinerary = activeHopItinerary,
                paused = minimapClusters.hopItineraryState.activePaused,
                collapsed = minimapClusters.hopItineraryState.hudCollapsed,
                onToggleCollapsed = host.hopItineraryController::toggleHudCollapsed,
                onNextStop = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    val _ = host.hopItineraryController.teleportToNextStop()
                },
                onSkipStop = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    val _ = host.hopItineraryController.skipCurrentStop()
                },
                onTogglePause = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    if (minimapClusters.hopItineraryState.activePaused) {
                        host.hopItineraryController.resumeActiveItinerary()
                    } else {
                        host.hopItineraryController.pauseActiveItinerary()
                    }
                },
                onExit = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    host.hopItineraryController.exitActiveItinerary()
                },
                maxWidth = effectiveMaxWidth,
                scale = hudOverlayLayout.hopItineraryScale,
            )
        } else {
            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.HOP_ITINERARY)
        }
    }
}

@Composable
private fun WorldScreenState.WorldMacroAndDesktopCameraClusters(
    boxScope: BoxScope,
    state: WorldHudOverlayResolvedState,
) {
    val base = state.base
    val macroDesktop = state.macroDesktop
    val minimapClusters = state.minimapClusters
    if (minimapClusters.mountMacroStripCluster) {
        WorldHud2dClusterSlot(
            boxScope = boxScope,
            metrics = state.metrics,
            clusterId = Hud2dClusterId.MACRO_STRIP,
            defaultAlignment = Alignment.BottomCenter,
            hingeSafeVerticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
            hingePaneTestTag = "world_macro_strip_hinge_pane",
            defaultModeModifierProvider = { overlayMetrics ->
                val isBookConstrained = overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                val isTabletopConstrained = overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                val endPadding = if (isBookConstrained) {
                    HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
                } else {
                    maxOf(HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH, base.trailingDrawerClearance)
                }
                val effectiveBottomPadding = clampTabletopOverlayBottomPaddingDp(
                    bottomPaddingDp = macroDesktop.macroStripBottomPadding,
                    paneHeightDp = overlayMetrics.paneHeightDp,
                    isTabletopConstrained = isTabletopConstrained,
                )
                Modifier.padding(
                    start = HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH,
                    end = endPadding,
                    bottom = effectiveBottomPadding,
                )
            },
        ) { _ ->
            if (minimapClusters.showMacroStripContent) {
                HudMacroStripOverlay(
                    macros = base.hudTapMacros,
                    canShowHuds = rlvaCanShowHud,
                    recordModeEnabled = hudMacroRecordModeEnabled,
                    onTriggerMacro = { macro -> triggerHudMacroWithFeedback(macro) },
                    onToggleRecordMode = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        hudMacroRecordModeEnabled = !hudMacroRecordModeEnabled
                    },
                    onCollapse = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        host.setHudMacroStripVisible(false)
                    },
                    scale = hudOverlayLayout.macroStripScale,
                    modifier = Modifier.onSizeChanged { size ->
                        macroStripWidthPx = size.width
                        macroStripHeightPx = size.height
                    },
                )
            } else {
                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MACRO_STRIP)
            }
        }
    }
    val placement = macroDesktop.desktopCameraHudPlacement
    val hoistDesktopCameraHud = shouldHoistDesktopCameraHud(
        hasOverlayBridge = desktopCameraHudOverlayBridge != null,
        isDesktopFloatersActive = isDesktopFloatersActive,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
    )
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = state.metrics.maxWidth.value,
        viewportHeightDp = state.metrics.maxHeight.value,
    )
    val hoistedResolvedBounds = resolveHoistedDesktopCameraHudBounds(
        resolvedBounds = state.metrics.resolved2dClusterPlacements[Hud2dClusterId.DESKTOP_CAMERA_HUD]?.bounds,
        hasCustomPosition = hudOverlayLayout.clusterPositionFor(
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
            activeOrientation,
        ) != null,
        suspendCustomPositions = state.metrics.isOneHandedActive || state.metrics.foldableSafePanes.isConstrained,
    )
    SyncHoistedDesktopCameraHudBridge(
        bridge = desktopCameraHudOverlayBridge,
        hoistActive = hoistDesktopCameraHud,
        visible = !zenMode && !base.showArPassthroughHud && minimapClusters.showDesktopCameraHudContent && placement != null,
        camMode = camMode,
        placement = placement,
        resolvedBounds = hoistedResolvedBounds,
        hudScale = hudOverlayLayout.desktopCameraHudScale,
        onAction = { action ->
            applyDesktopCameraHudAction(
                cameraRig = renderer.cameraRig,
                action = action,
                avatarYawRadians = host.session.bodyYawRadians,
            )
        },
        onClose = {
            onDismissDesktopCameraHud()
            if (isActive && !anyOverlayOpen && !desktopFloaterFocused && !host.worldInput.textInputFocused && !imeVisible) {
                requestViewportFocus(clearComposeFocus = true)
            }
        },
        onSizeMeasured = { widthPx, heightPx ->
            desktopCameraHudWidthPx = widthPx
            desktopCameraHudHeightPx = heightPx
            reportHud2dClusterSize(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                widthDp = with(density) { widthPx.toDp().value },
                heightDp = with(density) { heightPx.toDp().value },
            )
        },
    )
    if (!hoistDesktopCameraHud && minimapClusters.mountDesktopCameraHudCluster && placement != null) {
        WorldHud2dClusterSlot(
            boxScope = boxScope,
            metrics = state.metrics,
            clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
            defaultAlignment = Alignment.BottomEnd,
            defaultModeModifierProvider = { overlayMetrics ->
                val isBookConstrained = overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                val isTabletopConstrained = overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                val effectiveStartPadding = if (isBookConstrained) {
                    HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
                } else {
                    0.dp
                }
                val effectiveEndPadding = if (isBookConstrained) {
                    HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
                } else {
                    placement.panelEndPaddingDp
                }
                val effectiveBottomPadding = if (isTabletopConstrained) {
                    placement.panelBottomPaddingDp.coerceAtMost(
                        (overlayMetrics.paneHeightDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(0.dp),
                    )
                } else {
                    placement.panelBottomPaddingDp
                }
                Modifier.padding(
                    start = effectiveStartPadding,
                    end = effectiveEndPadding,
                    bottom = effectiveBottomPadding,
                )
            },
        ) { overlayMetrics ->
            if (minimapClusters.showDesktopCameraHudContent) {
                val isBookConstrained = overlayMetrics.isConstrained &&
                    overlayMetrics.postureKind == DevicePostureKind.BOOK
                val effectiveStartPadding = if (isBookConstrained) {
                    HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
                } else {
                    0.dp
                }
                val effectiveEndPadding = if (isBookConstrained) {
                    HUD_BOTTOM_CLUSTER_EDGE_PADDING + base.extraHudPadH
                } else {
                    placement.panelEndPaddingDp
                }
                val effectiveMaxWidthDp = if (overlayMetrics.isConstrained) {
                    minOf(
                        placement.maxPanelWidthDp,
                        (overlayMetrics.paneWidthDp - effectiveStartPadding - effectiveEndPadding).coerceAtLeast(0.dp),
                    )
                } else {
                    placement.maxPanelWidthDp
                }
                DesktopCameraHud(
                    camMode = camMode,
                    onAction = { action ->
                        applyDesktopCameraHudAction(
                            cameraRig = renderer.cameraRig,
                            action = action,
                            avatarYawRadians = host.session.bodyYawRadians,
                        )
                    },
                    onClose = {
                        onDismissDesktopCameraHud()
                        if (isActive && !anyOverlayOpen && !desktopFloaterFocused && !host.worldInput.textInputFocused && !imeVisible) {
                            requestViewportFocus(clearComposeFocus = true)
                        }
                    },
                    maxWidthDp = effectiveMaxWidthDp,
                    hudScale = hudOverlayLayout.desktopCameraHudScale,
                    onSizeMeasured = { widthPx, heightPx ->
                        desktopCameraHudWidthPx = widthPx
                        desktopCameraHudHeightPx = heightPx
                    },
                )
            } else {
                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD)
            }
        }
    }
    if (placement != null && !hud2dEditLayoutMode && !hasDesktopTaskbar) {
        with(boxScope) {
            HingeSafeOverlayFrame(
                verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                paneContentAlignment = Alignment.BottomEnd,
                paneTestTag = "world_desktop_camera_taskbar_toggle_hinge_pane",
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                val taskbarEndPadding = computeDesktopCameraTaskbarToggleEndPaddingDp(
                    placementEndPaddingDp = placement.taskbarEndPaddingDp,
                    extraHorizontalInsetDp = base.extraHudPadH,
                    isConstrained = overlayMetrics.isConstrained,
                    postureKind = overlayMetrics.postureKind,
                )
                DesktopCameraHudTaskbarToggle(
                    visible = desktopCameraHudVisible,
                    onToggle = { onToggleDesktopCameraHud() },
                    modifier = Modifier.padding(
                        end = taskbarEndPadding,
                        bottom = placement.taskbarBottomPaddingDp,
                    ),
                    hudScale = hudOverlayLayout.desktopCameraHudScale,
                    onSizeMeasured = { widthPx, heightPx ->
                        desktopCameraHudTaskbarWidthPx = widthPx
                        desktopCameraHudTaskbarHeightPx = heightPx
                    },
                )
            }
        }
    }
}
