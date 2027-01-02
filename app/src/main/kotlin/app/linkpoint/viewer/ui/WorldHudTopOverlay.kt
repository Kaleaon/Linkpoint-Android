package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal val WORLD_TOOLS_MENU_ICON = LinkpointIcons.Nav.TilesGrid
internal val WORLD_RELEASE_KEYS_ICON = LinkpointIcons.System.Unlocked

internal fun resolveActiveTopBannerKind(
    zenMode: Boolean = false,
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
): TopCenterBannerKind? = WorldHudBannerQueue.selectHighestPriority(
    hudAdjustActive = !zenMode && hudAdjustActive,
    hud2dLayoutEditActive = !zenMode && hud2dLayoutEditActive,
    diagnosticPickActive = !zenMode && diagnosticPickActive,
    mcpApprovalPending = mcpApprovalPending,
    lovenseConsentPending = !zenMode && lovenseConsentPending,
    griefGuardBannerVisible = !zenMode && griefGuardBannerVisible,
    safeArrivalActive = !zenMode && safeArrivalActive,
    regionBorderGuardVisible = !zenMode && regionBorderGuardVisible,
    crowdDietActive = !zenMode && crowdDietActive,
    friendsOnlyActive = !zenMode && friendsOnlyActive,
    parcelObjectHighlightActive = !zenMode && parcelObjectHighlightActive,
    renderFallbackVisible = !zenMode && renderFallbackVisible,
    landQuotaBannerVisible = !zenMode && landQuotaBannerVisible,
    autopilotActive = !zenMode && autopilotActive,
    captureStatusVisible = !zenMode && captureStatusVisible,
    worldFrozen = !zenMode && worldFrozen,
    tryOnSandboxActive = !zenMode && tryOnSandboxActive,
    cameraDecoupled = !zenMode && cameraDecoupled,
)

@Composable
internal fun WorldScreenState.resolveActiveTopBanner(
    effectiveCanShowHuds: Boolean,
    activeQuotaAlert: LandQuotaAlert?,
): TopCenterBannerKind? {
    // Slot 3 (Top-Center): Single-item priority banner queue (only highest-priority banner renders at a time; MCP approval stays visible in Zen mode)
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val tryOnHandoff by host.tryOnHandoff.collectAsStateWithLifecycle()
    val crowdDietState by host.crowdDietState.collectAsStateWithLifecycle()
    val renderFriendsOnly by host.renderFriendsOnly.collectAsStateWithLifecycle()
    val parcelObjectHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val parcelHighlightedLocalIds by host.session.parcelHighlightedLocalIds.collectAsStateWithLifecycle()
    return resolveActiveTopBannerKind(
        zenMode = zenMode,
        hudAdjustActive = effectiveCanShowHuds && hudEditLayoutMode && displayedHud != null,
        hud2dLayoutEditActive = hud2dEditLayoutMode,
        diagnosticPickActive = diagnosticPickMode,
        mcpApprovalPending = mcpPendingApprovals.isNotEmpty(),
        lovenseConsentPending = !doNotDisturb && lovenseStatus.enabled && lovenseStatus.pendingPrompts.isNotEmpty(),
        griefGuardBannerVisible = griefPanicShield.active || griefGuardState.latestBannerIncident != null,
        safeArrivalActive = safeArrivalOverride.active,
        regionBorderGuardVisible = regionBorderGuard.isWarningActive,
        crowdDietActive = crowdDietState.active,
        friendsOnlyActive = renderFriendsOnly,
        parcelObjectHighlightActive = parcelObjectHighlight != null || parcelHighlightedLocalIds.isNotEmpty(),
        renderFallbackVisible = renderBackendStatus.showFallbackBanner,
        landQuotaBannerVisible = activeQuotaAlert != null,
        autopilotActive = miniMapState.activeWaypoint != null || autoPilotState !is AutoPilotState.Idle,
        captureStatusVisible = !captureStatus.isNullOrBlank(),
        worldFrozen = freezeFrameEnabled && !capturingPhoto && !capturing360 && !retakingSnapshotPreview,
        tryOnSandboxActive = tryOnSession != null || tryOnHandoff != null,
        cameraDecoupled = isCameraDecoupled,
    )
}

@Composable
internal fun WorldScreenState.WorldHudTopOverlay(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    effectiveCanShowHuds: Boolean,
    activeTopBanner: TopCenterBannerKind?,
    activeQuotaAlert: LandQuotaAlert?,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            val topEssentialsCustom = !zenMode && !defaultSlotOccupancy.topEssentialsInDefaultSlot
            val topEssentialsInDefaultSlot = defaultSlotOccupancy.isTopEssentialsOccupyingDefaultSlot(
                showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
            )
            val effectiveDefaultTopEssentialsHeightDp = if (topEssentialsInDefaultSlot) {
                with(density) { topEssentialsHeightPx.toDp() }
            } else {
                0.dp
            }
            LaunchedEffect(isOneHandedActive, imeVisible, topEssentialsCustom) {
                if (isOneHandedActive) {
                    topEssentialsHeightPx = 0
                    topEndHudHeightPx = 0
                    topHudHeightPx = 0
                } else if (topEssentialsCustom) {
                    topEssentialsHeightPx = 0
                    topHudHeightPx = topEndHudHeightPx
                }
                if (!shouldShowOneHandedUtilityRail(isOneHandedActive = isOneHandedActive, imeVisible = imeVisible)) {
                    oneHandedUtilityRailHeightPx = 0
                }
            }
            // Slot 1 (Top-Start): Compact 3-pill essentials bar (Voice, Quick, Tools)
            if (!zenMode) {
                val perfLagActive = hudVisibility.showPerformanceOverlays
                if (!isOneHandedActive && (hudVisibility.showTopEssentialsBar || hud2dEditLayoutMode)) {
                    DisposableEffect(Unit) {
                        onDispose {
                            topEssentialsHeightPx = 0
                            topHudHeightPx = topEndHudHeightPx
                        }
                    }
                    val topEssentialsInsets = resolveTopEssentialsContainerInsets(
                        densityTokens = LocalLinkpointDensity.current,
                        extraHudPadH = extraHudPadH,
                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                    )
                    val topEssentialsTopPadPx = with(density) { topEssentialsInsets.topPadding.roundToPx() }
                    val topLeadingChromeClearancePx = with(density) { topLeadingChromeClearanceDp.roundToPx() }
                    var topEssentialsContentHeightPx by remember { mutableIntStateOf(0) }
                    val updateTopEssentialsHeight: (Int) -> Unit = { contentHeightPx ->
                        val measuredHeightPx = if (!hud2dEditLayoutMode && !topEssentialsCustom) {
                            contentHeightPx + topEssentialsTopPadPx
                        } else {
                            contentHeightPx
                        }
                        val defaultSlotHeightPx = if (topEssentialsCustom) 0 else measuredHeightPx
                        topEssentialsHeightPx = defaultSlotHeightPx
                        val sharedTopBarHeightPx = if (topLeadingChromeClearancePx > 0) 0 else defaultSlotHeightPx
                        topHudHeightPx = maxOf(sharedTopBarHeightPx, topEndHudHeightPx)
                    }
                    LaunchedEffect(
                        topEssentialsContentHeightPx,
                        topEssentialsTopPadPx,
                        topLeadingChromeClearancePx,
                        hud2dEditLayoutMode,
                        topEssentialsCustom,
                    ) {
                        if (topEssentialsContentHeightPx > 0) {
                            updateTopEssentialsHeight(topEssentialsContentHeightPx)
                        }
                    }
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        defaultAlignment = Alignment.TopStart,
                        modifierProvider = {
                            Modifier.onSizeChanged {
                                topEssentialsContentHeightPx = it.height
                                updateTopEssentialsHeight(it.height)
                            }
                        },
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveEndPadding = if (isBookConstrained) {
                                topEssentialsInsets.startPadding
                            } else {
                                topStartEndPadding
                            }
                            Modifier.padding(
                                start = topEssentialsInsets.startPadding,
                                top = topEssentialsInsets.topPadding,
                                end = effectiveEndPadding,
                            )
                        },
                    ) { _ ->
                        if (hudVisibility.showTopEssentialsBar) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.TOP_ESSENTIALS)
                        }
                    }
                }
                // Decoupled Performance & Lag overlays cluster (defaults directly below Top Essentials bar)
                if (perfLagActive || hud2dEditLayoutMode) {
                    val startPad = perfLagLayout.startPaddingDp
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.PERF_LAG,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveEndPadding = if (isBookConstrained) {
                                startPad
                            } else {
                                perfLagLayout.endPaddingDp
                            }
                            val effectiveTopOffset = if (isBookConstrained && !isOneHandedActive) {
                                maxOf(
                                    perfLagLayout.topOffsetDp,
                                    computePerfLagTopOffsetDp(
                                        showTopEssentialsBar = topEssentialsInDefaultSlot,
                                        measuredTopEssentialsHeightDp = effectiveDefaultTopEssentialsHeightDp,
                                        measuredTopEndHeightDp = 0.dp,
                                        viewportWidthDp = overlayMetrics.paneWidthDp,
                                        topStartEndPadding = effectiveEndPadding,
                                        startPadding = startPad,
                                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                                    ),
                                )
                            } else {
                                perfLagLayout.topOffsetDp
                            }
                            Modifier.padding(
                                start = startPad,
                                top = effectiveTopOffset,
                                end = effectiveEndPadding,
                            )
                        },
                    ) { overlayMetrics ->
                        if (perfLagActive) {
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val isTabletopConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                            val effectiveEndPadding = if (isBookConstrained) {
                                startPad
                            } else {
                                perfLagLayout.endPaddingDp
                            }
                            val effectiveTopOffset = if (isBookConstrained && !isOneHandedActive) {
                                maxOf(
                                    perfLagLayout.topOffsetDp,
                                    computePerfLagTopOffsetDp(
                                        showTopEssentialsBar = topEssentialsInDefaultSlot,
                                        measuredTopEssentialsHeightDp = effectiveDefaultTopEssentialsHeightDp,
                                        measuredTopEndHeightDp = 0.dp,
                                        viewportWidthDp = overlayMetrics.paneWidthDp,
                                        topStartEndPadding = effectiveEndPadding,
                                        startPadding = startPad,
                                        extraHudPadTop = extraHudPadTop + topLeadingChromeClearanceDp,
                                    ),
                                )
                            } else {
                                perfLagLayout.topOffsetDp
                            }
                            val effectiveAvailableWidth = if (overlayMetrics.isConstrained) {
                                computeTopStartAvailableWidth(
                                    viewportWidthDp = overlayMetrics.paneWidthDp,
                                    topStartEndPadding = effectiveEndPadding,
                                    startPadding = startPad,
                                    perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                                )
                            } else {
                                perfLagLayout.availableWidthDp
                            }
                            val effectiveMaxHeightDp = when {
                                isBookConstrained -> computePerfOverlayMaxHeightDp(
                                    viewportHeightDp = overlayMetrics.paneHeightDp,
                                    topOffsetDp = effectiveTopOffset,
                                    bottomClearanceDp = hudBottomClearance,
                                )

                                isTabletopConstrained -> computePerfOverlayMaxHeightDp(
                                    viewportHeightDp = overlayMetrics.paneHeightDp,
                                    topOffsetDp = effectiveTopOffset,
                                    bottomClearanceDp = 8.dp,
                                )

                                else -> perfLagLayout.maxHeightDp
                            }
                            val mobileHealthState = if (perfMonitorEnabled) {
                                val trafficSnapshot by host.meteredTrafficSnapshot.collectAsStateWithLifecycle()
                                val thermalState by host.thermalPresetState.collectAsStateWithLifecycle()
                                val savedPreset by host.cellularDataSaverPreset.collectAsStateWithLifecycle()
                                val effectivePreset by host.effectiveCellularDataSaverPreset.collectAsStateWithLifecycle()
                                val thermalAutoEnabled by host.cellularThermalCoordinationEnabled.collectAsStateWithLifecycle()
                                val topSubsystem = trafficSnapshot.breakdown.topSubsystem
                                MobileHealthOverlayState(
                                    thermalHealthLevel = thermalState.healthLevel,
                                    thermalStepDownActive = thermalState.thermalStepDownActive,
                                    effectivePreset = effectivePreset,
                                    savedPreset = savedPreset,
                                    thermalCoordinationEnabled = thermalAutoEnabled,
                                    topSubsystem = topSubsystem,
                                    topSubsystemBytes = topSubsystem?.let { trafficSnapshot.breakdown.bytesFor(it) } ?: 0L,
                                    hourlyForecastMbPerHour = trafficSnapshot.forecast.mbPerHour,
                                    meteredSessionBytes = trafficSnapshot.sessionBytes,
                                )
                            } else {
                                null
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                WorldStatsAndPerformanceOverlay(
                                    perfMonitorEnabled = perfMonitorEnabled,
                                    showRenderStats = showRenderStats,
                                    latestWorldStatsFlow = host.latestWorldStats,
                                    preloadTelemetryFlow = host.predictivePreloadTelemetry,
                                    vramBudgetMb = effectiveVramBudgetMb,
                                    developerMode = developerMode,
                                    onDisablePerfMonitor = { host.setPerformanceMonitorEnabled(false) },
                                    maxOverlayWidth = effectiveAvailableWidth,
                                    showLagMeter = showLagMeter,
                                    simTelemetryFlow = host.session.simTelemetry,
                                    regionName = currentRegion?.name,
                                    onDisableLagMeter = { host.setShowLagMeter(false) },
                                    circuitPingRttMsProvider = { host.session.currentCircuit?.lastPingRttMs },
                                    circuitPacketLossRatioProvider = {
                                        host.session.currentCircuit?.telemetrySnapshot()
                                            ?.takeIf { it.hasUdpActivity }
                                            ?.windowPacketLossRatio
                                    },
                                    assetTelemetryProvider = host::assetPipelineTelemetrySnapshot,
                                    streamerStatsProvider = host::textureStreamerTelemetrySnapshot,
                                    networkTelemetryProvider = host::networkTelemetrySnapshot,
                                    avatarComplexityProvider = host::avatarComplexitySummarySnapshot,
                                    perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                                    maxOverlayHeight = effectiveMaxHeightDp,
                                    telemetryVerbosity = telemetryVerbosity,
                                    onOpenTextureConsole = { showTextureConsoleSheet = true },
                                    mobileHealthState = mobileHealthState,
                                    onSelectDataSaverPreset = host::setCellularDataSaverPreset,
                                    onToggleThermalCoordination = host::setCellularThermalCoordinationEnabled,
                                )
                            }
                            if (showTextureConsoleSheet && viewportOverlayIsolationState.allows(ViewportOverlayTier.MODAL_SHEET)) {
                                TextureConsoleHostSheet(
                                    host = host,
                                    onDismiss = { showTextureConsoleSheet = false },
                                )
                            }
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.PERF_LAG)
                        }
                    }
                }
            }

            if (isOneHandedActive) {
                if (shouldShowOneHandedUtilityRail(isOneHandedActive = isOneHandedActive, imeVisible = imeVisible)) {
                    DisposableEffect(Unit) {
                        onDispose { oneHandedUtilityRailHeightPx = 0 }
                    }
                    // One-Handed Thumb-Arc Utility Rail: relocates Slot 1 essentials & Slot 2 top-end controls
                    // (Zen toggle, MCP Kill Switch, audio mute, notifications, HUD restore, and 1-tap hand swap)
                    // into a compact reachable vertical rail inward of the active thumb's movement/action stack.
                    val movementPadMeasuredWidthDp = with(density) { movementPadWidthPx.toDp() }
                    val actionClusterMeasuredWidthDp = with(density) { actionClusterWidthPx.toDp() }
                    val fallbackOuterStackWidthDp = if (!zenMode) {
                        maxOf(
                            movementPadMeasuredWidthDp,
                            actionClusterMeasuredWidthDp,
                            joystickDiameter,
                        ) + HUD_SLOT_HORIZONTAL_GUTTER
                    } else {
                        0.dp
                    }
                    val edgePadding = 12.dp + extraHudPadH
                    val solvedRail = oneHandedLayout?.utilityRailBounds
                    val railLeftPadding = when {
                        zenMode -> edgePadding

                        effectiveOneHandedMode == OneHandedHudMode.LEFT_THUMB && solvedRail != null ->
                            solvedRail.left.dp.coerceAtLeast(edgePadding)

                        effectiveOneHandedMode == OneHandedHudMode.LEFT_THUMB ->
                            edgePadding + fallbackOuterStackWidthDp

                        else -> edgePadding
                    }
                    val railRightPadding = when {
                        zenMode -> edgePadding

                        effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB && solvedRail != null ->
                            (maxWidth - solvedRail.right.dp).coerceAtLeast(edgePadding)

                        effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB ->
                            edgePadding + fallbackOuterStackWidthDp

                        else -> edgePadding
                    }
                    val railHorizontalAlignment = bottomSlots.physicalMovementPadHorizontalAlignment
                    val railMaxWidth = solvedRail?.width?.dp?.coerceAtLeast(HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH)
                        ?: HUD_ONE_HANDED_UTILITY_RAIL_DEFAULT_WIDTH
                    val effectiveBannerHeight = with(density) { topBannerHeightPx.toDp() }
                        .coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT)
                    val liveMaxRailHeight = (
                        maxHeight - hudBottomClearance - hudTopClearance - effectiveBannerHeight - HUD_SLOT_VERTICAL_GUTTER * 2
                        ).coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val maxRailHeight = oneHandedLayout?.maxUtilityRailHeightDp?.dp?.let { solvedMax ->
                        minOf(solvedMax.coerceAtLeast(HUD_MIN_TOUCH_TARGET), liveMaxRailHeight)
                    } ?: liveMaxRailHeight
                    val look = LocalLinkpointLook.current
                    val scriptDebugState by host.session.scriptDebugState.collectAsStateWithLifecycle()
                    val mcpKillSwitchVisible = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged
                    val releaseKeysVisible = shouldShowReleaseKeysChip(scriptControls)
                    val railSpec = resolveOneHandedUtilityRailSpec(
                        zenMode = zenMode,
                        showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
                        mcpKillSwitchVisible = mcpKillSwitchVisible,
                        releaseKeysVisible = releaseKeysVisible,
                    )
                    val secondaryToolActive = activeTool in SECONDARY_WORLD_TOOLS ||
                        quickTouch || showRenderStats || showLagMeter || perfMonitorEnabled || miniMapState.visible || avatarPoseState.enabled || aoRuntime.enabled || (mcpStatus is McpRuntimeStatus.Running) || (rlvaEnabled && rlvaRestrictions.isNotEmpty()) || lovenseStatus.isActiveOutput
                    val demotedToolActive = hasActiveOneHandedDemotedTool(
                        activeTool = activeTool,
                        complexityXRayEnabled = complexityXRayEnabled,
                        scriptDebugHasEntries = scriptDebugState.entries.isNotEmpty(),
                        scriptDebugUnreadCount = scriptDebugState.unreadCount,
                        audioMasterMuted = audioSettings.masterMuted,
                        liveFaceActive = liveFaceState.isStreaming || liveFaceState.userRequested,
                        hasActiveBeacon = activeBeacon != null,
                        hasDiagnosticOverlays = renderDebugFilter.hasActiveDiagnosticOverlays,
                        objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                    )
                    val oneHandedToolsActive = secondaryToolActive || demotedToolActive
                    val railButtonSize = topEssentialsChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val quickChipCd = stringResource(FeatureWorldToolsR.string.world_hud_quick_chip)
                    val toolsChipCd = stringResource(FeatureWorldToolsR.string.shell_root_split_cockpit_tools)
                    val swapCd = stringResource(
                        if (effectiveOneHandedMode == OneHandedHudMode.RIGHT_THUMB) {
                            FeatureWorldToolsR.string.world_one_handed_swap_to_left_cd
                        } else {
                            FeatureWorldToolsR.string.world_one_handed_swap_to_right_cd
                        },
                    )
                    Column(
                        modifier = Modifier
                            .align(bottomSlots.physicalMovementPadAlignment)
                            .absolutePadding(
                                left = railLeftPadding,
                                right = railRightPadding,
                                bottom = hudBottomClearance,
                            )
                            .widthIn(
                                min = HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH,
                                max = railMaxWidth,
                            )
                            .heightIn(max = maxRailHeight)
                            .onSizeChanged { oneHandedUtilityRailHeightPx = it.height }
                            .verticalScroll(rememberScrollState())
                            .testTag("world_one_handed_utility_rail"),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        horizontalAlignment = railHorizontalAlignment,
                    ) {
                        if (railSpec.showCoreEssentials) {
                            VoiceCockpitPill(
                                host = host,
                                onOpenControls = {
                                    openOrToggleVoiceControls(toggle = true)
                                },
                                minHeight = railButtonSize,
                                itemSpacing = topEssentialsSpacing,
                                iconOnly = true,
                            )
                            ThemedHudIconButton(
                                onClick = {
                                    selectedPick = null
                                    camControlsExpanded = false
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    activeTool = if (activeTool == ActiveWorldTool.QUICK_PREFS) ActiveWorldTool.NONE else ActiveWorldTool.QUICK_PREFS
                                },
                                active = activeTool == ActiveWorldTool.QUICK_PREFS,
                                accent = cs.primary,
                                playInteractionSound = false, // ui-audio-quiet: opening quick prefs tool drawer emits transition audio
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .focusRequester(quickPrefsTriggerFocusRequester)
                                    .semantics { contentDescription = quickChipCd }
                                    .testTag("world_quick_prefs_chip"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.Sliders,
                                    contentDescription = null,
                                )
                            }
                            ThemedHudIconButton(
                                onClick = {
                                    selectedPick = null
                                    camControlsExpanded = false
                                    lastToolTriggerFocus = toolsMenuTriggerFocusRequester
                                    activeTool = if (activeTool == ActiveWorldTool.TOOLS_MENU) ActiveWorldTool.NONE else ActiveWorldTool.TOOLS_MENU
                                },
                                active = oneHandedToolsActive,
                                accent = cs.tertiary,
                                playInteractionSound = false, // ui-audio-quiet: opening tools menu drawer emits transition audio
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .focusRequester(toolsMenuTriggerFocusRequester)
                                    .semantics { contentDescription = toolsChipCd }
                                    .testTag("world_tools_menu_chip"),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = WORLD_TOOLS_MENU_ICON,
                                        contentDescription = null,
                                    )
                                    if (demotedToolActive) {
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = look.badgeShape,
                                            containerColor = cs.tertiary,
                                            contentColor = cs.onTertiary,
                                            useDefaultBorder = false,
                                            allowBorderlessInBrutalist = false,
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(8.dp)
                                                .testTag("world_one_handed_tools_active_indicator"),
                                        ) {}
                                    }
                                }
                            }
                        }
                        if (railSpec.showReleaseKeys) {
                            val releaseKeysCd = stringResource(FeatureWorldToolsR.string.world_release_keys_cd)
                            ThemedHudIconButton(
                                onClick = { releaseScriptControlsWithHaptic() },
                                active = true,
                                accent = cs.primary,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .semantics { contentDescription = releaseKeysCd }
                                    .testTag("world_release_keys_chip"),
                            ) {
                                Icon(
                                    imageVector = WORLD_RELEASE_KEYS_ICON,
                                    contentDescription = null,
                                )
                            }
                        }
                        if (railSpec.showMcpKillSwitch) {
                            McpHudKillSwitchChip(
                                killSwitchEngaged = mcpKillSwitchEngaged,
                                pendingCount = mcpPendingApprovals.size,
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD) },
                                onOpenCenter = {
                                    selectedPick = null
                                    lastToolTriggerFocus = mcpKillChipFocusRequester
                                    if (zenMode) {
                                        onToggleZen()
                                    }
                                    onOpenMoreDestination("MCP_AGENT")
                                },
                                modifier = Modifier.focusRequester(mcpKillChipFocusRequester),
                                minSize = railButtonSize,
                                scale = hudOverlayLayout.topEssentialsScale,
                            )
                        }
                        if (railSpec.showZenControls) {
                            MasterAudioMuteButton(
                                muted = audioSettings.masterMuted,
                                onToggle = host::toggleMasterMute,
                                tonalFloating = true,
                                minSize = railButtonSize,
                                modifier = Modifier.testTag("world_zen_master_mute_button"),
                            )
                            NotificationBellButton(
                                host = host,
                                onClick = host::openNotificationDrawer,
                                tonalFloating = true,
                                testTagName = "world_zen_notifications_button",
                                minSize = railButtonSize,
                            )
                        }
                        if (railSpec.showRestoreControls) {
                            WorldHudRestoreControls(
                                quickPrefsOpen = activeTool == ActiveWorldTool.QUICK_PREFS,
                                quickPrefsTriggerFocusRequester = quickPrefsTriggerFocusRequester,
                                onToggleQuickPrefs = {
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    toggleTool(ActiveWorldTool.QUICK_PREFS)
                                },
                                onRestoreAllHud = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.showAllHudClusters()
                                },
                                minSize = railButtonSize,
                                scale = hudOverlayLayout.topEssentialsScale,
                            )
                        }
                        if (railSpec.showZenToggle) {
                            WorldZenToggleButton(
                                zenMode = zenMode,
                                hapticsEnabled = hapticsEnabled,
                                onToggleZen = onToggleZen,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .testTag("world_zen_toggle"),
                            )
                        }
                        if (railSpec.showSwapButton) {
                            ThemedHudIconButton(
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.swapHudOneHandedSide()
                                },
                                active = false,
                                accent = cs.primary,
                                modifier = Modifier
                                    .size(railButtonSize)
                                    .semantics { contentDescription = swapCd }
                                    .testTag("world_one_handed_swap_button"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.SwapHorizontal,
                                    contentDescription = null,
                                )
                            }
                        }
                    }
                }
            } else {
                // Slot 2 (Top-End): 1-tap Zen 3D toggle (plus always-reachable MCP Kill Switch chip & Zen Notification Center badge)
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    horizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
                    paneContentAlignment = Alignment.TopEnd,
                    paneTestTag = "world_top_end_controls_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) { overlayMetrics ->
                    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                    val topEndBottomPadPx = with(density) {
                        LocalLinkpointDensity.current.menuItemVerticalPadding.roundToPx()
                    }
                    val topEndMeasureAndPadModifier = Modifier
                        .onSizeChanged {
                            topEndHudWidthPx = it.width
                            val measuredBottomEdgePx = (it.height - topEndBottomPadPx).coerceAtLeast(0)
                            topEndHudHeightPx = measuredBottomEdgePx
                            val sharedTopStartHeightPx = if (topEssentialsCustom || topLeadingChromeClearanceDp > 0.dp) {
                                0
                            } else {
                                topEssentialsHeightPx
                            }
                            topHudHeightPx = maxOf(sharedTopStartHeightPx, measuredBottomEdgePx)
                        }
                        .padding(
                            top = LocalLinkpointDensity.current.menuItemVerticalPadding + extraHudPadTop,
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding + extraHudPadH,
                            bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        )
                    val topEndButtonSize = topEssentialsChipMinHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val topEndControlsContent: @Composable () -> Unit = {
                        if (mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged) {
                            McpHudKillSwitchChip(
                                killSwitchEngaged = mcpKillSwitchEngaged,
                                pendingCount = mcpPendingApprovals.size,
                                onKillSwitch = { host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD) },
                                onOpenCenter = {
                                    selectedPick = null
                                    lastToolTriggerFocus = mcpKillChipFocusRequester
                                    if (zenMode) {
                                        onToggleZen()
                                    }
                                    onOpenMoreDestination("MCP_AGENT")
                                },
                                modifier = Modifier.focusRequester(mcpKillChipFocusRequester),
                                minSize = topEndButtonSize,
                                scale = hudOverlayLayout.topEssentialsScale,
                            )
                        }
                        if (zenMode) {
                            MasterAudioMuteButton(
                                muted = audioSettings.masterMuted,
                                onToggle = host::toggleMasterMute,
                                tonalFloating = true,
                                minSize = topEndButtonSize,
                                modifier = Modifier.testTag("world_zen_master_mute_button"),
                            )
                            NotificationBellButton(
                                host = host,
                                onClick = host::openNotificationDrawer,
                                tonalFloating = true,
                                testTagName = "world_zen_notifications_button",
                                minSize = topEndButtonSize,
                            )
                        }
                        if (!zenMode && !hudVisibility.showTopEssentialsBar) {
                            WorldHudRestoreControls(
                                quickPrefsOpen = activeTool == ActiveWorldTool.QUICK_PREFS,
                                quickPrefsTriggerFocusRequester = quickPrefsTriggerFocusRequester,
                                onToggleQuickPrefs = {
                                    lastToolTriggerFocus = quickPrefsTriggerFocusRequester
                                    toggleTool(ActiveWorldTool.QUICK_PREFS)
                                },
                                onRestoreAllHud = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    host.showAllHudClusters()
                                },
                                minSize = topEndButtonSize,
                                scale = hudOverlayLayout.topEssentialsScale,
                            )
                        }
                        WorldZenToggleButton(
                            zenMode = zenMode,
                            hapticsEnabled = hapticsEnabled,
                            onToggleZen = onToggleZen,
                            modifier = Modifier
                                .size(topEndButtonSize)
                                .testTag("world_zen_toggle"),
                        )
                    }
                    if (overlayMetrics.isConstrained) {
                        ThemedFlowActionRow(
                            modifier = Modifier
                                .widthIn(max = overlayMetrics.paneWidthDp)
                                .then(topEndMeasureAndPadModifier)
                                .testTag("world_top_end_controls_row"),
                            horizontalSpacing = spacing,
                            verticalSpacing = spacing,
                            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.End),
                            itemVerticalAlignment = Alignment.CenterVertically,
                            fillMaxWidth = false,
                        ) {
                            topEndControlsContent()
                        }
                    } else {
                        Row(
                            modifier = topEndMeasureAndPadModifier.testTag("world_top_end_controls_row"),
                            horizontalArrangement = Arrangement.spacedBy(spacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            topEndControlsContent()
                        }
                    }
                }
            }

            // Non-interactive safe-margin guide when adjusting a 3D HUD attachment
            if (!zenMode && effectiveCanShowHuds && hudEditLayoutMode && displayedHud != null) {
                World3dHudSafeRectGuide(hudOverlayLayout = hudOverlayLayout)
            }

            // Slot 3 banner slot & land watchdog lease prompt
            val minimapTopClearance = minimapClearance.minimapTopClearance
            val minimapBudget = minimapClearance.minimapBudget
            val topBannerLayout = minimapClearance.topBannerLayout
            val thumbDockBottomPadding = computeOneHandedThumbDockBannerBottomPadding(
                maxHeightDp = maxHeight,
                hudTopClearance = hudTopClearance,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
                measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
                measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                zenMode = zenMode,
                imeVisible = imeVisible,
                oneHandedLayout = oneHandedLayout,
                measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
            )
            val bottomClusterClearance = if (zenMode || imeVisible) {
                hudBottomClearance
            } else {
                hudBottomClearance + maxOf(
                    with(density) { movementPadHeightPx.toDp() },
                    with(density) { actionClusterHeightPx.toDp() },
                )
            }
            val baseBannerTopClearance = if (zenMode) computeHudTopClearance(0.dp) else hudTopClearance
            val rawAvailableBannerHeight = maxHeight - baseBannerTopClearance - bottomClusterClearance - 8.dp
            val topBannerStartPadding = maxOf(
                topBannerLayout.startPaddingDp,
                if (rawAvailableBannerHeight < 48.dp && movementPadHeightPx > 0) {
                    64.dp
                } else {
                    12.dp
                },
            )
            val topCenterBannerIntersectsLeadingChrome = doesCenteredOverlayIntersectLeadingClearance(
                containerWidthDp = maxWidth,
                centeredWidthDp = topBannerLayout.maxWidthDp,
                occupiedLeadingWidthDp = topLeadingChromeOccupiedWidthDp,
                startPaddingDp = topBannerStartPadding,
                endPaddingDp = topBannerLayout.endPaddingDp,
            )
            val topCenterBannerIntersectsCenterChrome = doesCenteredOverlayIntersectCenterClearance(
                containerWidthDp = maxWidth,
                centeredWidthDp = topBannerLayout.maxWidthDp,
                occupiedCenterWidthDp = topCenterChromeOccupiedWidthDp,
                startPaddingDp = topBannerStartPadding,
                endPaddingDp = topBannerLayout.endPaddingDp,
            )
            val bannerTopClearance = maxOf(
                baseBannerTopClearance,
                if (topCenterBannerIntersectsLeadingChrome) {
                    topLeadingChromeClearanceDp + HUD_SLOT_VERTICAL_GUTTER
                } else {
                    0.dp
                },
                if (topCenterBannerIntersectsCenterChrome) {
                    topCenterChromeClearanceDp + HUD_SLOT_VERTICAL_GUTTER
                } else {
                    0.dp
                },
            )
            val topBannerMaxHeight = (maxHeight - bannerTopClearance - bottomClusterClearance - 8.dp).coerceAtLeast(48.dp)
            // Floating 3D Mini-Map HUD (automatically hidden while any bottom sheet or chat mini-feed is expanded).
            // Composed before WorldTopCenterBannerSlot so priority top banners (including Hud2dLayoutEditBanner's
            // Done button) stay above the minimap cluster/placeholder in Z-order and never have taps intercepted.
            if (!zenMode) {
                val minimapContentVisible = miniMapState.visible && !anyBottomSheetExpanded && !dockedTrailingDrawerActive
                if (minimapContentVisible || hud2dEditLayoutMode) {
                    val minimapFontScale = currentEffectiveFontScale()
                    val minimapLargeTypeEnabled = LocalLargeTypeEnabled.current
                    val minimapDensityTokens = LocalLinkpointLook.current.densityTokens
                    WorldHud2dClusterSlot(
                        boxScope = boxScope,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.MINIMAP,
                        defaultAlignment = Alignment.TopEnd,
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val baseEndPad = LocalLinkpointDensity.current.listSpacing + extraHudPadH
                            val endPad = maxOf(baseEndPad, sideToolbarEndClearance)
                            val startPad = if (isBookConstrained) {
                                baseEndPad
                            } else {
                                sideToolbarStartClearance
                            }
                            Modifier.padding(
                                top = minimapTopClearance,
                                start = startPad,
                                end = endPad,
                            )
                        },
                    ) { overlayMetrics ->
                        if (minimapContentVisible) {
                            val effectiveMinimapBudget = if (overlayMetrics.isConstrained) {
                                val paneBottomMargin = if (overlayMetrics.postureKind == DevicePostureKind.BOOK) {
                                    hudBottomClearance
                                } else {
                                    8.dp
                                }
                                val paneAvailableHeightDp = (
                                    overlayMetrics.paneHeightDp - minimapTopClearance - paneBottomMargin
                                    ).coerceAtLeast(0.dp)
                                computeMinimapBudget(
                                    viewportWidthDp = overlayMetrics.paneWidthDp,
                                    availableHeightDp = paneAvailableHeightDp,
                                    scale = hudOverlayLayout.minimapScale,
                                    extraHorizontalInsetDp = extraHudPadH,
                                    isPanned = miniMapState.isPanned,
                                    fontScale = minimapFontScale,
                                    largeTypeEnabled = minimapLargeTypeEnabled,
                                    densityTokens = minimapDensityTokens,
                                    sideToolbarStartClearanceDp = if (overlayMetrics.postureKind == DevicePostureKind.BOOK) 0.dp else sideToolbarStartClearance,
                                    sideToolbarEndClearanceDp = sideToolbarEndClearance,
                                )
                            } else {
                                minimapBudget
                            }
                            val effectiveCompactMinimap = if (overlayMetrics.isConstrained) {
                                overlayMetrics.paneWidthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH
                            } else {
                                isCompactMinimap
                            }
                            WorldHudMinimapClusterBox(
                                showMinimap = !anyBottomSheetExpanded && !dockedTrailingDrawerActive,
                                minimapTopClearance = minimapTopClearance,
                                extraHudPadH = extraHudPadH,
                                compact = effectiveCompactMinimap,
                                widthOverride = effectiveMinimapBudget.widthDp,
                                canvasSizeOverride = effectiveMinimapBudget.canvasSizeDp,
                                collapsedToPill = effectiveMinimapBudget.collapsedToPill,
                                maxHeightDp = effectiveMinimapBudget.totalHeightDp,
                                showHintLine = effectiveMinimapBudget.showHintLine,
                                minimapScale = hudOverlayLayout.minimapScale,
                            )
                        } else {
                            Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MINIMAP)
                        }
                    }
                }
            }
            if (activeTopBanner != null) {
                WorldHudTopCenterBannerHost(
                    boxScope = boxScope,
                    metrics = metrics,
                    activeTopBanner = activeTopBanner,
                    activeQuotaAlert = activeQuotaAlert,
                    bannerTopClearance = bannerTopClearance,
                    topBannerStartPadding = topBannerStartPadding,
                    topBannerMaxHeight = topBannerMaxHeight,
                    thumbDockBottomPadding = thumbDockBottomPadding,
                )
            }
            if (viewportOverlayIsolationState.allows(ViewportOverlayTier.MODAL_SHEET)) {
                LandWatchdogLeasePromptHost(host = host, signal = pendingLeasePrompt)
            }
        }
    }
}

@Composable
private fun WorldScreenState.WorldHudTopCenterBannerHost(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    activeTopBanner: TopCenterBannerKind,
    activeQuotaAlert: LandQuotaAlert?,
    bannerTopClearance: Dp,
    topBannerStartPadding: Dp,
    topBannerMaxHeight: Dp,
    thumbDockBottomPadding: Dp,
) {
    with(boxScope) {
        with(metrics) {
            val topBannerLayout = minimapClearance.topBannerLayout
            val topBannerBoundsDp = resolveEditTopBannerBoundsDp(
                activeTopBanner = activeTopBanner,
                isOneHandedActive = isOneHandedActive,
                viewportWidthDp = maxWidth.value,
                viewportHeightDp = maxHeight.value,
                hudTopClearanceDp = bannerTopClearance.value,
                topBannerLayout = topBannerLayout,
                measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
                edgeMarginDp = topBannerStartPadding.value,
                isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl,
            )
            WorldTopCenterBannerSlot(
                activeTopBanner = activeTopBanner,
                zenMode = zenMode,
                hudTopClearance = bannerTopClearance,
                topBannerMaxWidth = topBannerLayout.maxWidthDp,
                topBannerStartPadding = topBannerStartPadding,
                topBannerEndPadding = topBannerLayout.endPaddingDp,
                topBannerMaxHeight = topBannerMaxHeight,
                anchorAboveThumbDock = isOneHandedActive,
                thumbDockBottomPadding = thumbDockBottomPadding,
                active2dDragGuide = active2dDragGuide,
                topBannerBoundsDp = topBannerBoundsDp,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                movementPadScale = hudOverlayLayout.movementPadScale,
                hudScale = hudOverlayLayout.topEssentialsScale,
                onHeightChanged = { topBannerHeightPx = it },
                host = host,
                renderer = renderer,
                wornHuds = wornHuds,
                displayedHud = displayedHud,
                hudScalePercent = hudScalePercent,
                onHudScalePercentChange = { hudScalePercent = it },
                onExitHudEditLayoutMode = { hudEditLayoutMode = false },
                hasCustom2dHudPositions = hudOverlayLayout.hasCustomClusterPositions(active2dOrientation),
                active2dOrientation = active2dOrientation,
                onReset2dHudLayout = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    resetHud2dClusterPositionsWithUndo(
                        host = host,
                        ctx = ctx,
                        scope = scope,
                        snackbarHost = worldSnackbarHost,
                        orientation = active2dOrientation,
                    )
                },
                onExitHud2dEditLayoutMode = {
                    performHaptic(HapticEffect.CONFIRM)
                    exitHud2dEditLayoutMode()
                },
                onCancelDiagnosticPick = { diagnosticPickMode = false },
                mcpStatus = mcpStatus,
                mcpKillSwitchEngaged = mcpKillSwitchEngaged,
                mcpPendingApprovals = mcpPendingApprovals,
                mcpKillChipFocusRequester = mcpKillChipFocusRequester,
                renderBackendStatus = renderBackendStatus,
                onOpenGraphicsSettings = onOpenGraphicsSettings,
                miniMapState = miniMapState,
                autoPilotState = autoPilotState,
                captureStatus = captureStatus,
                captureInProgress = capturingPhoto || capturing360,
                onDismissCaptureStatus = { captureStatus = null },
                onResumeFreezeFrame = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    setFreezeFrameEnabled(false)
                },
                camMode = camMode,
                camFocusTarget = camFocusTarget,
                regionBorderGuard = regionBorderGuard,
                vehicleAutoSlowEnabled = vehicleCockpitState.autoSlowEnabled,
                vehicleAutoSlowTriggered = vehicleCockpitState.autoSlowTriggered,
                onToggleVehicleAutoSlow = ::toggleVehicleAutoSlow,
                griefPanicShield = griefPanicShield,
                safeArrivalOverride = safeArrivalOverride,
                griefGuardState = griefGuardState,
                activeQuotaAlert = activeQuotaAlert,
                onOpenGriefGuardTray = {
                    selectedPick = null
                    activeTool = ActiveWorldTool.GRIEF_GUARD_TRAY
                },
            )
        }
    }
}

private fun resolveEditTopBannerBoundsDp(
    activeTopBanner: TopCenterBannerKind,
    isOneHandedActive: Boolean,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    hudTopClearanceDp: Float,
    topBannerLayout: TopBannerSlotLayout,
    measuredBannerHeightDp: Float,
    edgeMarginDp: Float,
    isRtl: Boolean,
): HudRect? = if (activeTopBanner == TopCenterBannerKind.HUD_2D_LAYOUT_EDIT && !isOneHandedActive) {
    WorldHudSlotLayout.computeTopBannerBounds(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        hudTopClearanceDp = hudTopClearanceDp,
        topBannerLayout = topBannerLayout,
        measuredBannerHeightDp = measuredBannerHeightDp,
        edgeMarginDp = edgeMarginDp,
        isRtl = isRtl,
    )
} else {
    null
}
