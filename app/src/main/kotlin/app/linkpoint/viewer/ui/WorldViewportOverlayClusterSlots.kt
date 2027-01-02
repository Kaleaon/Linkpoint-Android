package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame

internal fun handleDesktopCameraHudAction(
    cameraRig: CameraRig,
    action: DesktopCameraHudAction,
    avatarYawRadians: Float?,
    isWorldActive: Boolean,
    anyOverlayOpen: Boolean,
    onRequestViewportFocus: () -> Unit,
) {
    applyDesktopCameraHudAction(
        cameraRig = cameraRig,
        action = action,
        avatarYawRadians = avatarYawRadians,
    )
    if (
        action == DesktopCameraHudAction.TOGGLE_MODE &&
        cameraRig.mode == CameraMode.MOUSELOOK &&
        isWorldActive &&
        !anyOverlayOpen
    ) {
        onRequestViewportFocus()
    }
}

@Composable
internal fun WorldScreenState.WorldHopItineraryClusterSlot(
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
                displayStopOverride = minimapClusters.hopItineraryState.activeDisplayStop,
                onHuntPrim = { stop ->
                    performHaptic(HapticEffect.CHIP_TAP)
                    val _ = host.hopItineraryController.armHuntPrimSearch(stopId = stop.id, explicitTrigger = true)
                    val dockedOpener = onOpenDockedPane
                    if (isSplitCockpitDocked && dockedOpener != null) {
                        dockedOpener(SplitCockpitPane.OBJECTS)
                    } else {
                        onOpenMoreDestination("AREA_SEARCH")
                    }
                },
                onTogglePrizeClaimed = { stop ->
                    performHaptic(HapticEffect.CHIP_TAP)
                    host.hopItineraryController.toggleStopPrizeClaimed(activeHopItinerary.id, stop.id)
                },
            )
        } else {
            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.HOP_ITINERARY)
        }
    }
}

@Composable
internal fun WorldScreenState.WorldMacroAndDesktopCameraClusters(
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
    val onDesktopCameraHudAction: (DesktopCameraHudAction) -> Unit = { action ->
        handleDesktopCameraHudAction(
            cameraRig = renderer.cameraRig,
            action = action,
            avatarYawRadians = host.session.bodyYawRadians,
            isWorldActive = isActive,
            anyOverlayOpen = anyOverlayOpen,
            onRequestViewportFocus = { requestViewportFocus(clearComposeFocus = true) },
        )
    }
    SyncHoistedDesktopCameraHudBridge(
        bridge = desktopCameraHudOverlayBridge,
        hoistActive = hoistDesktopCameraHud,
        visible = !zenMode && !base.showArPassthroughHud && minimapClusters.showDesktopCameraHudContent && placement != null,
        camMode = camMode,
        placement = placement,
        resolvedBounds = hoistedResolvedBounds,
        extraHudPadH = base.extraHudPadH,
        hudScale = hudOverlayLayout.desktopCameraHudScale,
        onAction = onDesktopCameraHudAction,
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
                    onAction = onDesktopCameraHudAction,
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
