package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RegionBorderGuardState
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.promoteGriefGuardIncidentToWatchlist
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun BoxScope.WorldTopCenterBannerSlot(
    activeTopBanner: TopCenterBannerKind,
    zenMode: Boolean,
    hudTopClearance: Dp,
    topBannerMaxWidth: Dp,
    topBannerStartPadding: Dp = 12.dp,
    topBannerEndPadding: Dp = 12.dp,
    topBannerMaxHeight: Dp = Dp.Unspecified,
    onHeightChanged: (Int) -> Unit,
    host: ViewerHost,
    renderer: WorldRenderEngine,
    wornHuds: List<HudOption>,
    displayedHud: Long?,
    hudScalePercent: Int,
    onHudScalePercentChange: (Int) -> Unit,
    onExitHudEditLayoutMode: () -> Unit,
    hasCustom2dHudPositions: Boolean,
    onReset2dHudLayout: () -> Unit,
    onExitHud2dEditLayoutMode: () -> Unit,
    active2dOrientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.DEFAULT,
    onCancelDiagnosticPick: () -> Unit,
    mcpStatus: McpRuntimeStatus,
    mcpKillSwitchEngaged: Boolean,
    mcpPendingApprovals: List<McpPendingApproval>,
    mcpKillChipFocusRequester: FocusRequester,
    renderBackendStatus: RenderBackendStatus,
    onOpenGraphicsSettings: () -> Unit,
    miniMapState: MiniMapState,
    autoPilotState: AutoPilotState,
    captureStatus: String?,
    captureInProgress: Boolean,
    onDismissCaptureStatus: () -> Unit,
    onResumeFreezeFrame: () -> Unit,
    camMode: CameraMode,
    camFocusTarget: CameraFocusTarget?,
    regionBorderGuard: RegionBorderGuardState = RegionBorderGuardState.SAFE,
    vehicleAutoSlowEnabled: Boolean = true,
    vehicleAutoSlowTriggered: Boolean = false,
    onToggleVehicleAutoSlow: () -> Unit = {},
    griefPanicShield: GriefPanicShieldState,
    safeArrivalOverride: SafeArrivalOverrideState = SafeArrivalOverrideState(),
    griefGuardState: GriefGuardState,
    activeQuotaAlert: LandQuotaAlert? = null,
    onOpenGriefGuardTray: () -> Unit,
    anchorAboveThumbDock: Boolean = false,
    thumbDockBottomPadding: Dp = 0.dp,
    active2dDragGuide: Hud2dActiveDragGuide? = null,
    topBannerBoundsDp: HudRect? = null,
    dockedTrailingDrawerActive: Boolean = false,
    movementPadScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    hudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val performHaptic = rememberHapticPerformer()
    val scope = rememberCoroutineScope()
    val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
    val parcelObjectHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val parcelHighlightedLocalIds by host.session.parcelHighlightedLocalIds.collectAsStateWithLifecycle()
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val isTryOnActive = tryOnSession != null
    val windowClass = currentLinkpointWindowClass()
    val bannerStartPadding = if (
        shouldUseCompactTopBannerStartPadding(
            windowClass = windowClass,
            effectiveFontScale = currentEffectiveFontScale(),
        )
    ) {
        64.dp
    } else {
        12.dp
    }
    val slotAlignment = if (anchorAboveThumbDock) Alignment.BottomCenter else Alignment.TopCenter
    val verticalAnchor = if (anchorAboveThumbDock) {
        HingeSafeOverlayVerticalAnchor.BOTTOM
    } else {
        HingeSafeOverlayVerticalAnchor.TOP
    }
    HingeSafeOverlayFrame(
        verticalAnchor = verticalAnchor,
        horizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive),
        paneContentAlignment = slotAlignment,
        paneTestTag = "world_top_center_banner_hinge_pane",
        modifier = Modifier.fillMaxSize(),
    ) { overlayMetrics ->
        val isBookConstrained = overlayMetrics.isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.BOOK
        val paneEndPaddingCandidate = if (isBookConstrained && dockedTrailingDrawerActive) {
            12.dp
        } else {
            topBannerEndPadding
        }
        val effectiveStartPadding = if (
            !anchorAboveThumbDock &&
            isBookConstrained &&
            (overlayMetrics.paneWidthDp - topBannerStartPadding - paneEndPaddingCandidate) < HUD_TOP_BANNER_MIN_CLEAR_SPAN
        ) {
            12.dp
        } else {
            maxOf(topBannerStartPadding, bannerStartPadding)
        }
        val effectiveEndPadding = if (
            !anchorAboveThumbDock &&
            isBookConstrained &&
            (
                dockedTrailingDrawerActive ||
                    (overlayMetrics.paneWidthDp - effectiveStartPadding - paneEndPaddingCandidate) < HUD_TOP_BANNER_MIN_CLEAR_SPAN
                )
        ) {
            12.dp
        } else {
            paneEndPaddingCandidate
        }
        val effectiveMaxWidth = if (overlayMetrics.isConstrained) {
            val horizontalMargins = if (anchorAboveThumbDock) 24.dp else (effectiveStartPadding + effectiveEndPadding)
            minOf(topBannerMaxWidth, (overlayMetrics.paneWidthDp - horizontalMargins).coerceAtLeast(0.dp))
        } else {
            topBannerMaxWidth
        }
        val outerModifier = if (anchorAboveThumbDock) {
            val topPadding = if (
                overlayMetrics.isConstrained &&
                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
            ) {
                0.dp
            } else {
                hudTopClearance
            }
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(
                    top = topPadding,
                    bottom = thumbDockBottomPadding,
                    start = LocalLinkpointDensity.current.screenPadding,
                    end = LocalLinkpointDensity.current.screenPadding,
                )
        } else {
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(
                    top = if (zenMode) computeHudTopClearance(0.dp) else hudTopClearance,
                    start = effectiveStartPadding,
                    end = effectiveEndPadding,
                )
        }
        Box(
            modifier = outerModifier.zIndex(1f),
            contentAlignment = slotAlignment,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = effectiveMaxWidth)
                    .then(
                        if (topBannerMaxHeight != Dp.Unspecified) {
                            Modifier
                                .heightIn(max = topBannerMaxHeight)
                                .verticalScroll(rememberScrollState())
                        } else {
                            Modifier
                        },
                    )
                    .onSizeChanged { onHeightChanged(it.height) }
                    .testTag("world_top_center_banner_slot"),
                contentAlignment = slotAlignment,
            ) {
                when (activeTopBanner) {
                    TopCenterBannerKind.HUD_ADJUST -> {
                        val activeHudLabel = wornHuds.firstOrNull { it.localId == displayedHud }?.label ?: "HUD"
                        HudAdjustModeBanner(
                            activeHudLabel = activeHudLabel,
                            hudScalePercent = hudScalePercent,
                            onReset = {
                                renderer.resetHudLayout()
                                onHudScalePercentChange((renderer.hudScaleFactor * 100f).roundToInt())
                            },
                            onDone = {
                                performHaptic(HapticEffect.CONFIRM)
                                onExitHudEditLayoutMode()
                            },
                        )
                    }

                    TopCenterBannerKind.HUD_2D_LAYOUT_EDIT -> {
                        Hud2dLayoutEditBanner(
                            hasCustomPositions = hasCustom2dHudPositions,
                            onResetLayout = onReset2dHudLayout,
                            onDone = onExitHud2dEditLayoutMode,
                            orientation = active2dOrientation,
                            gridDensity = hudOverlayLayout.gridDensity,
                            snapToGrid = hudOverlayLayout.snapToGrid,
                            onGridDensityChange = host::setHud2dGridDensity,
                            onSnapToGridChange = host::setHud2dSnapToGrid,
                            dimmedForDragOverlap = isHud2dDragOverlappingBanner(
                                activeDragGuide = active2dDragGuide,
                                bannerBoundsDp = topBannerBoundsDp,
                            ),
                            scrollable = topBannerMaxHeight == Dp.Unspecified,
                        )
                    }

                    TopCenterBannerKind.DIAGNOSTIC_PICK -> {
                        DiagnosticPickModeBanner(
                            onInspectReticle = { renderer.pickDiagnosticCenter() },
                            onCancel = onCancelDiagnosticPick,
                        )
                    }

                    TopCenterBannerKind.MCP_APPROVAL -> {
                        val mcpChipVisible = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged
                        mcpPendingApprovals.firstOrNull()?.let { pendingApproval ->
                            McpApprovalOverlayCard(
                                pending = pendingApproval,
                                queueCount = mcpPendingApprovals.size,
                                onDecision = host::resolveMcpApproval,
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.APPROVAL_CARD) },
                                onExtend = host::extendMcpApproval,
                                restoreFocusRequester = if (mcpChipVisible) mcpKillChipFocusRequester else null,
                            )
                        }
                    }

                    TopCenterBannerKind.LOVENSE_CONSENT -> {
                        LovenseConsentBanner(host = host)
                    }

                    TopCenterBannerKind.GRIEF_GUARD -> {
                        GriefGuardHudBanner(
                            panicShield = griefPanicShield,
                            griefGuardState = griefGuardState,
                            onOpenQuarantineTray = onOpenGriefGuardTray,
                            onTurnOffPanicShield = { host.setGriefPanicShieldActive(false) },
                            onUndoIncident = { targetId ->
                                val _ = host.restoreGriefGuardIncident(targetId)
                            },
                            onPromoteWatchlist = { incident ->
                                val _ = host.promoteGriefGuardIncidentToWatchlist(incident)
                            },
                            onDismissBanner = host::dismissGriefGuardBanner,
                        )
                    }

                    TopCenterBannerKind.SAFE_ARRIVAL -> {
                        SafeArrivalHudBanner(
                            safeArrivalState = safeArrivalOverride,
                            onRestoreNormalVisuals = host::restoreNormalVisualsFromSafeArrival,
                            crowdDietState = crowdDietState,
                            isTryOnActive = isTryOnActive,
                            onRestoreCrowdDietOutfit = {
                                if (host.tryOnSession.value == null) {
                                    scope.launch {
                                        val _ = host.restoreCrowdDietOutfit()
                                    }
                                }
                            },
                        )
                    }

                    TopCenterBannerKind.REGION_BORDER_GUARD -> {
                        RegionBorderGuardBanner(
                            borderGuard = regionBorderGuard,
                            autoSlowEnabled = vehicleAutoSlowEnabled,
                            autoSlowTriggered = vehicleAutoSlowTriggered,
                            onToggleAutoSlow = onToggleVehicleAutoSlow,
                            scale = movementPadScale,
                        )
                    }

                    TopCenterBannerKind.CROWD_DIET -> {
                        CrowdDietHudBanner(
                            crowdDietState = crowdDietState,
                            isTryOnActive = isTryOnActive,
                            onRestoreOutfit = {
                                if (host.tryOnSession.value == null) {
                                    scope.launch {
                                        val _ = host.restoreCrowdDietOutfit()
                                    }
                                }
                            },
                        )
                    }

                    TopCenterBannerKind.FRIENDS_ONLY -> {
                        ShowFriendsOnlyHudBanner(
                            onShowAll = { host.setRenderFriendsOnly(false) },
                        )
                    }

                    TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT -> {
                        ParcelObjectHighlightHudBanner(
                            highlight = parcelObjectHighlight,
                            highlightedCount = parcelHighlightedLocalIds.size,
                            onClear = host.session::clearParcelObjectHighlight,
                        )
                    }

                    TopCenterBannerKind.RENDER_FALLBACK -> {
                        RenderFallbackModeBanner(
                            fallbackMessage = renderBackendStatus.fallbackReason?.formatLocalized()
                                ?: stringResource(
                                    R.string.render_fallback_running_gles,
                                    renderBackendStatus.detectedGlesLabel,
                                ),
                            onOpenSettings = {
                                host.dismissRenderFallbackNotice()
                                onOpenGraphicsSettings()
                            },
                            onDismiss = { host.dismissRenderFallbackNotice() },
                        )
                    }

                    TopCenterBannerKind.LAND_WATCHDOG -> {
                        LandWatchdogTopBanner(host = host, alert = activeQuotaAlert)
                    }

                    TopCenterBannerKind.AUTOPILOT -> {
                        WorldAutopilotTopBanner(
                            host = host,
                            waypoint = miniMapState.activeWaypoint,
                            autoPilotState = autoPilotState,
                        )
                    }

                    TopCenterBannerKind.CAPTURE_STATUS -> {
                        if (!captureStatus.isNullOrBlank()) {
                            WorldCaptureStatusBanner(
                                status = captureStatus,
                                captureInProgress = captureInProgress,
                                onDismiss = onDismissCaptureStatus,
                            )
                        }
                    }

                    TopCenterBannerKind.WORLD_FROZEN -> {
                        WorldFrozenBanner(
                            onResume = onResumeFreezeFrame,
                        )
                    }

                    TopCenterBannerKind.TRY_ON_SANDBOX -> {
                        if (!rememberRlvaInventoryLocked(host)) {
                            TryOnSandboxBannerHost(
                                host = host,
                                maxWidth = effectiveMaxWidth,
                            )
                        }
                    }

                    TopCenterBannerKind.CAMERA_RESET -> {
                        DecoupledCameraResetPill(
                            camMode = camMode,
                            focusTarget = camFocusTarget,
                            hudScale = hudScale,
                            onReset = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                renderer.cameraRig.resetToDefault(host.session.bodyYawRadians)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorldAutopilotTopBanner(
    host: ViewerHost,
    waypoint: WaypointTarget?,
    autoPilotState: AutoPilotState,
) {
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val displayPrivacyPolicy by host.displayPrivacyPolicy.collectAsStateWithLifecycle()
    val localPrivacyPolicy = LocalDisplayPrivacyPolicy.current
    val rlvaCanShowLocation = !displayPrivacyPolicy.hideLocation && !localPrivacyPolicy.hideLocation
    val selfPosVec = agentPos ?: Vec3(128f, 128f, 25f)
    WaypointAutopilotStrip(
        selfPos = selfPosVec,
        waypoint = waypoint,
        autoPilotState = autoPilotState,
        onStop = { host.stopWalkToWaypoint("Cancelled by user") },
        rlvaCanShowLocation = rlvaCanShowLocation,
    )
}
