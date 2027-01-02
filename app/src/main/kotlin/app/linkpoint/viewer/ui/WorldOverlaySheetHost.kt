package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.activeEvidenceAccountScope
import app.linkpoint.viewer.clipGriefGuardIncidentToEvidenceLocker
import app.linkpoint.viewer.openShoppingWishlist
import app.linkpoint.viewer.setVisualComfortAutoQuarantineStrobes
import app.linkpoint.viewer.setVisualComfortGlareCeiling
import app.linkpoint.viewer.setVisualComfortMode
import app.linkpoint.viewer.setVisualComfortSmoothSkyLightning
import app.linkpoint.viewer.setVisualComfortStrobeRateCap
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.UnifiedSoundSection
import app.linkpoint.viewer.ui.components.UnifiedSoundSheetContent
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.unblockAllGriefGuardSpam
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldScreenState.WorldModalToolSheetHost(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pictureInPictureEnabled by host.pictureInPictureEnabled.collectAsStateWithLifecycle()
    with(boxScope) {
        with(metrics) {
            val activeToolbarPickerEdge = toolbarButtonsPickerEdge
            if (activeToolbarPickerEdge != null && viewportOverlayIsolationState.allows(ViewportOverlayTier.MODAL_SHEET)) {
                HudToolbarToyboxSheet(
                    host = host,
                    initialEdge = activeToolbarPickerEdge,
                    onDismiss = { toolbarButtonsPickerEdge = null },
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                )
            }
            // Bottom Sheet: Camera Modes & Categorized World Tools Modal Sheets (never top-anchored)
            if (!zenMode && pick == null) {
                if (!showSnapshotPreview && activeTool == ActiveWorldTool.COMMAND_PALETTE) {
                    WorldCommandPaletteSheet(
                        host = host,
                        startVoiceOnOpen = commandPaletteStartVoice,
                        playTransitionSound = false,
                        onDismiss = {
                            commandPaletteStartVoice = false
                            activeTool = ActiveWorldTool.NONE
                        },
                        onDispatchShortcutAction = { actionId ->
                            dispatchCommandPaletteShortcut(
                                actionId = actionId,
                                host = host,
                                onOpenMoreDestination = onOpenMoreDestination,
                                onOpenWorldMap = onOpenWorldMap,
                                onOpenWorldTool = { tool -> openTool(tool) },
                            )
                        },
                        modifier = Modifier.predictiveBackSheetPreview(
                            progress = worldBackPreviewState.progress,
                            reducedMotion = worldReducedMotion,
                        ),
                    )
                } else if (
                    !showSnapshotPreview &&
                    activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET &&
                    (activeTool != ActiveWorldTool.VOICE_MIXER || (!isSplitCockpitDocked && !isDesktopFloatersActive))
                ) {
                    val toolSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    val isToolsMenu = activeTool == ActiveWorldTool.TOOLS_MENU
                    val modalToolPaneTitle = when (activeTool) {
                        ActiveWorldTool.TOOLS_MENU -> stringResource(R.string.world_tools_sheet_title)
                        ActiveWorldTool.VOICE_MIXER -> stringResource(R.string.social_voice_title)
                        ActiveWorldTool.RLVA_AUDIT -> "RLVa Status & Audit"
                        ActiveWorldTool.LOVENSE_CONTROL -> stringResource(R.string.settings_lovense_sheet_title)
                        ActiveWorldTool.LSL_BRIDGE -> stringResource(R.string.lsl_bridge_sheet_title)
                        ActiveWorldTool.AVATAR_HEALTH -> stringResource(R.string.world_avatar_health_title)
                        ActiveWorldTool.COMBAT_STATUS -> stringResource(R.string.world_combat_status_title)
                        ActiveWorldTool.PARCEL_BUDGET -> stringResource(FeatureWorldToolsR.string.world_parcel_budget_title)
                        ActiveWorldTool.VENUE_PROFILE -> stringResource(R.string.venue_profile_sheet_title)
                        ActiveWorldTool.GRIEF_GUARD_TRAY -> stringResource(R.string.world_grief_guard_tray_title)
                        ActiveWorldTool.VISUAL_COMFORT -> stringResource(R.string.world_visual_comfort_title)
                        ActiveWorldTool.GESTURES -> stringResource(R.string.world_gestures_title)
                        ActiveWorldTool.TARGET_PICKER -> stringResource(FeatureWorldToolsR.string.world_target_picker_title)
                        else -> stringResource(R.string.world_tools_sheet_title)
                    }
                    WorldModalToolSheet(
                        onDismissRequest = { activeTool = ActiveWorldTool.NONE },
                        isToolsMenu = isToolsMenu,
                        paneTitleText = modalToolPaneTitle,
                        sheetState = toolSheetState,
                        accentColor = cs.primary,
                        closeTestTag = "world_tools_close_button",
                        playTransitionSound = false,
                        headerFocusRequester = activeDrawerFocusRequester,
                        modifier = Modifier
                            .testTag(if (isToolsMenu) "world_tools_drawer" else "world_active_tool_sheet")
                            .predictiveBackSheetPreview(
                                progress = worldBackPreviewState.progress,
                                reducedMotion = worldReducedMotion,
                            ),
                    ) {
                        when (activeTool) {
                            ActiveWorldTool.TOOLS_MENU -> {
                                WorldToolsMenuSheetContent(
                                    avatarPoseEnabled = avatarPoseState.enabled,
                                    liveFaceStreaming = liveFaceState.isStreaming || liveFaceState.userRequested,
                                    onToggleLiveFace = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        onToggleLiveFace()
                                    },
                                    aoEnabled = aoRuntime.enabled,
                                    aoSlotShortLabel = stringResource(aoRuntime.detectedSlot.shortLabelRes()),
                                    activeTool = activeTool,
                                    miniMapVisible = miniMapState.visible,
                                    quickTouch = quickTouch,
                                    statsVisible = showRenderStats || perfMonitorEnabled,
                                    lagMeterVisible = showLagMeter,
                                    pictureInPictureEnabled = pictureInPictureEnabled,
                                    developerMode = developerMode,
                                    diagnosticPickMode = diagnosticPickMode,
                                    rlvaEnabled = rlvaEnabled,
                                    rlvaRestrictionsCount = rlvaRestrictions.size,
                                    lovenseEnabled = lovenseConfig.enabled,
                                    lovensePanicStopped = lovenseStatus.panicStopped,
                                    lslBridgeActive = host.lslBridgeStatus.collectAsStateWithLifecycle().value.let {
                                        it.flightAssistBoostActive || it.moveLockActive
                                    },
                                    complexityXRayEnabled = complexityXRayEnabled,
                                    onToggleComplexityXRay = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.setComplexityXRayEnabled(!complexityXRayEnabled)
                                    },
                                    objectBudgetXRayEnabled = objectBudgetXRayEnabled,
                                    onToggleObjectBudgetXRay = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.setObjectBudgetXRayEnabled(!objectBudgetXRayEnabled)
                                    },
                                    mcpActiveOrKilled = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged,
                                    griefPanicShieldActive = griefPanicShield.active,
                                    griefGuardIncidentCount = griefGuardState.activeIncidentCount,
                                    visualComfortMode = host.visualComfortMode.collectAsStateWithLifecycle().value,
                                    recentTeleports = recentTeleports,
                                    canTeleportNow = PlacesUiLogic.canExecuteLocationTeleport(
                                        connectionState = connectionState,
                                        rlvaEnabled = rlvaEnabled,
                                        canTeleportLocation = host.session.rlva.canTeleportLocation(),
                                    ),
                                    rlvaTeleportBlocked = rlvaEnabled && !host.session.rlva.canTeleportLocation(),
                                    isOffline = connectionState != ConnectionState.CONNECTED,
                                    onSelectTool = { tool ->
                                        selectedPick = null
                                        if (tool == ActiveWorldTool.COMMAND_PALETTE) {
                                            commandPaletteStartVoice = false
                                        }
                                        activeTool = tool
                                    },
                                    onCaptureSnapshot = {
                                        activeTool = ActiveWorldTool.NONE
                                        trigger2dSnapshot()
                                    },
                                    onOpenCameraPresets = {
                                        setCameraControlsExpanded(true)
                                    },
                                    onOpenWorldMap = {
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenWorldMap()
                                    },
                                    onOpenShoppingWishlist = {
                                        activeTool = ActiveWorldTool.NONE
                                        host.openShoppingWishlist()
                                    },
                                    onDropSpatialPin = {
                                        val pos = host.session.agentPosition.value
                                        openDropSpatialPinAt(pos?.x ?: 128f, pos?.y ?: 128f, pos?.z ?: 25f)
                                    },
                                    onToggleMiniMap = {
                                        val enable = !miniMapState.visible
                                        host.setMiniMapVisible(enable)
                                        if (enable) {
                                            selectedPick = null
                                            activeTool = ActiveWorldTool.NONE
                                        }
                                    },
                                    onToggleQuickTouch = { host.setQuickTouchEnabled(!quickTouch) },
                                    onTogglePictureInPicture = { host.setPictureInPictureEnabled(!pictureInPictureEnabled) },
                                    onToggleStats = {
                                        val statsVisible = showRenderStats || perfMonitorEnabled
                                        if (statsVisible) {
                                            host.setShowRenderStats(false)
                                            if (perfMonitorEnabled) host.setPerformanceMonitorEnabled(false)
                                        } else {
                                            host.setShowRenderStats(true)
                                        }
                                    },
                                    onToggleLagMeter = {
                                        host.setShowLagMeter(!showLagMeter)
                                    },
                                    onToggleDiagnosticPick = {
                                        diagnosticPickMode = !diagnosticPickMode
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onPanicStopLovense = { host.panicStopLovense() },
                                    onTriggerMcpKillSwitch = {
                                        host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_TOOLS)
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onToggleGriefPanicShield = {
                                        val _ = host.toggleGriefPanicShield()
                                    },
                                    onOpenMoreDestination = { dest ->
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenMoreDestination(dest)
                                    },
                                    onOpenAreaSearch = {
                                        activeTool = ActiveWorldTool.NONE
                                        val onOpenDockedPane = this@WorldModalToolSheetHost.onOpenDockedPane
                                        if (isSplitCockpitDocked && onOpenDockedPane != null) {
                                            onOpenDockedPane(SplitCockpitPane.OBJECTS)
                                        } else {
                                            onOpenMoreDestination("AREA_SEARCH")
                                        }
                                    },
                                    onOpenDiagnosticsMore = {
                                        activeTool = ActiveWorldTool.NONE
                                        scope.launch {
                                            surfaceViewRef?.let {
                                                SnapshotCapture.captureBugReportSnapshot(it)
                                                    ?.let(host::updateCachedViewportSnapshot)
                                            }
                                        }
                                        onOpenMoreDestination("DIAGNOSTICS")
                                    },
                                    onTeleportHistoryEntry = { entry ->
                                        performHaptic(HapticEffect.CONFIRM)
                                        activeTool = ActiveWorldTool.NONE
                                        host.teleportToHistoryLocation(entry)
                                    },
                                    onOpenFullTeleportHistory = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.openPlacesDrawer(PlacesTab.HISTORY)
                                        openTool(ActiveWorldTool.PLACES)
                                    },
                                    onClose = { activeTool = ActiveWorldTool.NONE },
                                    onHapticChipTap = { performHaptic(HapticEffect.CHIP_TAP) },
                                )
                            }

                            else -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = LocalLinkpointDensity.current.sectionSpacing,
                                        vertical = LocalLinkpointDensity.current.microSpacing,
                                    ),
                            ) {
                                when (activeTool) {
                                    ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked && !isDesktopFloatersActive) {
                                        UnifiedSoundSheetContent(
                                            host = host,
                                            onClose = { activeTool = ActiveWorldTool.NONE },
                                            initialSection = UnifiedSoundSection.VOICE,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    ActiveWorldTool.RLVA_AUDIT -> RlvaAuditSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.LOVENSE_CONTROL -> LovenseControlSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.LSL_BRIDGE -> LslBridgeControlSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.AVATAR_HEALTH -> AvatarHealthSheet(
                                        host = host,
                                        onResetSkeleton = {
                                            host.avatarPoser.resetAvatarPose()
                                            renderer.resetAvatarSkeleton(host.session.selfId)
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        onOpenAnimationExplorer = { activeTool = ActiveWorldTool.ANIMATION_EXPLORER },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.COMBAT_STATUS -> CombatStatusSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.VENUE_PROFILE -> ParcelVenueProfileSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.PARCEL_BUDGET -> ParcelBudgetInspectorSheet(
                                        host = host,
                                        onFocusObject = { row ->
                                            row.worldPos?.let { pos ->
                                                renderer.cameraRig.focusOn(pos)
                                            }
                                        },
                                        onInspectObject = { row ->
                                            val scope = host.session.currentParcelBudgetScope()
                                            val sceneObj = host.session.scene.get(row.localId)?.takeIf {
                                                row.fullId != null && it.fullId == row.fullId && scope?.containsRoot(it) == true
                                            }
                                            if (sceneObj != null) {
                                                val pos = host.session.scene.worldTransform(sceneObj)?.first ?: sceneObj.position
                                                openPick(
                                                    app.linkpoint.core.scene.PickHit(
                                                        obj = sceneObj,
                                                        distance = 0f,
                                                        worldPoint = pos,
                                                        localPoint = app.linkpoint.core.scene.Vec3.ZERO,
                                                        faceIndex = -1,
                                                        uv = app.linkpoint.core.scene.Vec3.ZERO,
                                                        isAvatar = false,
                                                        fullId = sceneObj.fullId ?: row.fullId,
                                                    ),
                                                    preferRadial = false,
                                                )
                                            }
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.GRIEF_GUARD_TRAY -> {
                                        val evidenceAccountScope = host.activeEvidenceAccountScope()
                                        val evidenceDossiers by remember(evidenceAccountScope) {
                                            host.incidentEvidenceLockerStore.observeDossiers(evidenceAccountScope)
                                        }.collectAsStateWithLifecycle()
                                        val evidenceCount = evidenceDossiers.size
                                        GriefGuardQuarantineTraySheet(
                                            panicShield = griefPanicShield,
                                            griefGuardState = griefGuardState,
                                            onSetPanicShieldActive = host::setGriefPanicShieldActive,
                                            onRestoreIncident = { targetId ->
                                                val _ = host.restoreGriefGuardIncident(targetId)
                                            },
                                            onPromotePermanent = { incident ->
                                                val _ = host.promoteGriefGuardIncidentPermanent(incident)
                                            },
                                            onClipToEvidenceLocker = { incident ->
                                                val _ = host.clipGriefGuardIncidentToEvidenceLocker(incident)
                                            },
                                            onOpenEvidenceLocker = {
                                                activeTool = ActiveWorldTool.NONE
                                                host.openEvidenceLocker()
                                            },
                                            evidenceDossierCount = evidenceCount,
                                            onReportAbuse = { incident ->
                                                activeTool = ActiveWorldTool.NONE
                                                host.openAbuseReportForIncident(incident)
                                            },
                                            onUnblockAll = {
                                                val _ = host.unblockAllGriefGuardSpam()
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    ActiveWorldTool.VISUAL_COMFORT -> {
                                        val comfortSettings by host.visualComfortSettings.collectAsStateWithLifecycle()
                                        VisualComfortShieldSheet(
                                            settings = comfortSettings,
                                            panicShieldActive = griefPanicShield.active,
                                            activeQuarantineCount = griefGuardState.activeIncidentCount,
                                            onSelectMode = host::setVisualComfortMode,
                                            onToggleStrobeRateCap = host::setVisualComfortStrobeRateCap,
                                            onToggleGlareCeiling = host::setVisualComfortGlareCeiling,
                                            onToggleSmoothSkyLightning = host::setVisualComfortSmoothSkyLightning,
                                            onToggleAutoQuarantineStrobes = host::setVisualComfortAutoQuarantineStrobes,
                                            onOpenQuarantineTray = { activeTool = ActiveWorldTool.GRIEF_GUARD_TRAY },
                                            onTogglePanicShield = {
                                                val _ = host.toggleGriefPanicShield()
                                            },
                                            onClose = { activeTool = ActiveWorldTool.NONE },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    ActiveWorldTool.GESTURES -> WorldGesturesSheet(
                                        host = host,
                                        onOpenManager = {
                                            activeTool = ActiveWorldTool.NONE
                                            onOpenMoreDestination("GESTURES")
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.TARGET_PICKER -> WorldTargetPickerSheet(
                                        host = host,
                                        onSelectTarget = { hit ->
                                            val targetId = hit.fullId ?: hit.obj.fullId
                                            if (!hit.isAvatar) {
                                                host.session.requestObjectProperties(hit.obj.localId, targetId)
                                            }
                                            activeTool = ActiveWorldTool.NONE
                                            openPick(hit)
                                        },
                                        onOpenAreaSearch = {
                                            activeTool = ActiveWorldTool.NONE
                                            val onOpenDockedPane = this@WorldModalToolSheetHost.onOpenDockedPane
                                            if (isSplitCockpitDocked && onOpenDockedPane != null) {
                                                onOpenDockedPane(SplitCockpitPane.OBJECTS)
                                            } else {
                                                onOpenMoreDestination("AREA_SEARCH")
                                            }
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    else -> Unit
                                }
                            }
                        }
                    }
                }

                if (!showSnapshotPreview && hudMenuOpen) {
                    WorldWornHudSheet(
                        host = host,
                        renderer = renderer,
                        ctx = ctx,
                        connectionState = connectionState,
                        surfaceViewHeightPx = surfaceViewRef?.height?.takeIf { it > 0 },
                        wornHuds = wornHuds,
                        visibleHudIds = visibleHudIds,
                        detachedSessionHuds = detachedSessionHuds,
                        hudScalePercent = hudScalePercent,
                        performHaptic = performHaptic,
                        onDetachedSessionHudsChanged = { detachedSessionHuds = it },
                        onSyncHudState = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            if (displayedHud == null) hudEditLayoutMode = false
                        },
                        onHideAllHuds = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudEditLayoutMode = false
                            hudMenuOpen = false
                        },
                        onOpenScaleAndPadding = {
                            openHudLayoutSettingsFromWornHudSheet(
                                setHudMenuOpen = { hudMenuOpen = it },
                                clearSelectedPick = { selectedPick = null },
                                setCamControlsExpanded = { camControlsExpanded = it },
                                setHudEditLayoutMode = { hudEditLayoutMode = it },
                                setActiveTool = { activeTool = it },
                                onOpenHudLayoutSettings = onOpenHudLayoutSettings,
                            )
                        },
                        onOpenHudMediaTarget = { mediaTarget ->
                            quickTouchBanner = null
                            selectedPick = null
                            quickBuyTarget = null
                            hudEditLayoutMode = false
                            activeTool = ActiveWorldTool.NONE
                            hudMenuOpen = false
                            sharedMediaTarget = mediaTarget
                        },
                        onStartEditingHud = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            enterHudEditLayoutMode()
                        },
                        loupeModeEnabled = hudLoupeModeEnabled,
                        macroRecordModeEnabled = hudMacroRecordModeEnabled,
                        onToggleLoupeMode = {
                            hudLoupeModeEnabled = !hudLoupeModeEnabled
                            if (hudLoupeModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onToggleMacroRecordMode = {
                            hudMacroRecordModeEnabled = !hudMacroRecordModeEnabled
                            if (hudMacroRecordModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onDismiss = { hudMenuOpen = false },
                    )
                }
            }
        }
    }
}

/** Default caption lane clears the actual chat cluster, including its expanded mini-feed. */
internal fun computePromotedVoiceCaptionBottomPadding(
    showChatBar: Boolean,
    chatBarMinHeight: Dp,
    measuredChatBarHeight: Dp,
    measuredChatClusterHeight: Dp,
    extraHudBottomPadding: Dp,
): Dp {
    val chatClearance = if (showChatBar) {
        maxOf(chatBarMinHeight, measuredChatBarHeight, measuredChatClusterHeight)
    } else {
        0.dp
    }
    return chatClearance + 12.dp + extraHudBottomPadding
}

@Suppress("UNUSED_PARAMETER")
internal fun shouldShowLiveCaptionsOverlay(
    supported: Boolean,
    enabled: Boolean,
    voiceConnected: Boolean,
    hasTranscript: Boolean,
    zenMode: Boolean,
    camControlsExpanded: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
    allowVoiceCaptions: Boolean = true,
): Boolean = allowVoiceCaptions && supported && enabled && (voiceConnected || hasTranscript) &&
    !zenMode && !camControlsExpanded &&
    activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT

internal fun WorldScreenState.shouldShowLiveCaptionsOverlayFor(
    liveCaptionState: app.linkpoint.viewer.voice.VoiceCaptionState,
    liveVoiceState: app.linkpoint.core.voice.VoiceSessionState,
): Boolean = shouldShowLiveCaptionsOverlay(
    supported = liveCaptionState.supported,
    enabled = liveCaptionState.enabled,
    voiceConnected = liveVoiceState == app.linkpoint.core.voice.VoiceSessionState.CONNECTED,
    hasTranscript = liveCaptionState.hasTranscript,
    zenMode = zenMode,
    camControlsExpanded = camControlsExpanded,
    hud2dEditLayoutMode = hud2dEditLayoutMode,
    activeToolPresentationMode = activeTool.presentationMode,
    allowVoiceCaptions = rlvaCanReceiveChat && !privacyShield.isActive,
)

internal fun shouldShowLiveCaptionsPlaceholder(
    supported: Boolean,
    zenMode: Boolean,
    camControlsExpanded: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
    isOneHandedActive: Boolean = false,
): Boolean = hud2dEditLayoutMode && supported && !zenMode && !isOneHandedActive && !camControlsExpanded &&
    activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT
