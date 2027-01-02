package app.linkpoint.viewer.ui

import android.view.ViewGroup
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.ui.components.HapticEffect
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal fun shouldCancelActiveTouchGestures(
    isActive: Boolean,
    isInPip: Boolean,
    anyOverlayOpen: Boolean,
    hudLoupeActive: Boolean,
): Boolean = (!isActive || isInPip) || (anyOverlayOpen && !hudLoupeActive)

internal val WorldScreenState.viewportOverlayIsolationState: ViewportOverlayIsolationState
    get() = ViewportOverlayIsolationState(
        zenMode = zenMode,
        capturingPhoto = capturingPhoto,
        capturing360 = capturing360,
        isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
        showSnapshotPreview = showSnapshotPreview,
        showContactSheetStudio = showContactSheetStudio,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        hudEditLayoutMode = hudEditLayoutMode,
        cameraPassthroughActive = cameraPassthroughState.active,
        timelapseDimScreenActive = timelapseDimScreenActive,
        isInPip = isInPip,
    )

internal fun shouldShowDofTapFocusReticleOverlay(
    activeTool: ActiveWorldTool,
    dofEnabled: Boolean,
    isolationState: ViewportOverlayIsolationState,
): Boolean = activeTool == ActiveWorldTool.PHOTOTOOLS &&
    dofEnabled &&
    isolationState.allows(ViewportOverlayTier.CAPTURE_CHROME)

internal fun shouldShowDofTapFocusReticleOverlay(
    activeTool: ActiveWorldTool,
    dofEnabled: Boolean,
    zenMode: Boolean,
    capturingPhoto: Boolean,
    capturing360: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean,
    hud2dEditLayoutMode: Boolean,
    showSnapshotPreview: Boolean,
    cameraPassthroughActive: Boolean = false,
): Boolean = shouldShowDofTapFocusReticleOverlay(
    activeTool = activeTool,
    dofEnabled = dofEnabled,
    isolationState = ViewportOverlayIsolationState(
        zenMode = zenMode,
        capturingPhoto = capturingPhoto,
        capturing360 = capturing360,
        isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
        showSnapshotPreview = showSnapshotPreview,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        cameraPassthroughActive = cameraPassthroughActive,
    ),
)

internal fun invokeWorldBaseRightSoftKey(
    isCameraDecoupled: Boolean,
    onRecenterCamera: () -> Unit,
    onExitToChat: () -> Unit,
) {
    if (isCameraDecoupled) {
        onRecenterCamera()
    } else {
        onExitToChat()
    }
}

@Composable
internal fun RegisterWorldViewportSoftKeys(
    isActive: Boolean,
    isInPip: Boolean,
    zenMode: Boolean,
    theaterCockpitActive: Boolean,
    anyOverlayOpen: Boolean,
    textInputFocused: Boolean,
    imeVisible: Boolean,
    composeHudFocused: Boolean,
    isCameraDecoupled: Boolean,
    chatMiniFeedExpanded: Boolean,
    hudEditLayoutMode: Boolean,
    hud2dEditLayoutMode: Boolean,
    diagnosticPickMode: Boolean,
    onRequestViewportFocus: () -> Unit,
    onReleaseViewportFocusToHud: () -> Unit,
    onRecenterCamera: () -> Unit,
    onExitToChat: () -> Unit,
    onDismissChatMiniFeed: () -> Unit,
    onDismissHudEditLayoutMode: () -> Unit,
    onExitHud2dEditLayoutMode: () -> Unit,
    onDismissDiagnosticPickMode: () -> Unit,
) {
    val worldSoftKeyHudLabel = stringResource(R.string.world_soft_key_hud)
    val worldSoftKeyMoveLabel = stringResource(R.string.world_soft_key_move)
    val worldSoftKeySelectLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val worldSoftKeyBackLabel = stringResource(R.string.shell_soft_key_back)

    RegisterSoftKeys(
        left = if (composeHudFocused) {
            SoftKeyAction(
                label = worldSoftKeyMoveLabel,
                onInvoke = onRequestViewportFocus,
            )
        } else {
            SoftKeyAction(
                label = worldSoftKeyHudLabel,
                onInvoke = onReleaseViewportFocusToHud,
            )
        },
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = {
                invokeWorldBaseRightSoftKey(
                    isCameraDecoupled = isCameraDecoupled,
                    onRecenterCamera = onRecenterCamera,
                    onExitToChat = onExitToChat,
                )
            },
        ),
        enabled = shouldEnableWorldSoftKeys(
            isActive = isActive,
            isInPip = isInPip,
            zenMode = zenMode,
            theaterCockpitActive = theaterCockpitActive,
            anyOverlayOpen = anyOverlayOpen,
            textInputFocused = textInputFocused,
            imeVisible = imeVisible,
        ),
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = onDismissChatMiniFeed,
        ),
        enabled = isActive && !isInPip && !zenMode && chatMiniFeedExpanded,
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = onDismissHudEditLayoutMode,
        ),
        enabled = isActive && !isInPip && !zenMode && hudEditLayoutMode,
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = onExitHud2dEditLayoutMode,
        ),
        enabled = isActive && !isInPip && !zenMode && hud2dEditLayoutMode,
    )

    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            allowDuringTextInput = true,
            onInvoke = onDismissDiagnosticPickMode,
        ),
        enabled = isActive && !isInPip && !zenMode && diagnosticPickMode,
    )
}

@Composable
internal fun WorldScreenState.WorldViewportAndOverlayHost(
    onHudSharedMediaHostChanged: (ViewGroup) -> Unit,
    onHudSharedMediaHostReleased: (ViewGroup) -> Unit,
) {
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val hudInsetModifier = Modifier.worldHudOverlayInsetPadding(shellOverlayInsets)

    RegisterWorldViewportSoftKeys(
        isActive = isActive,
        isInPip = isInPip,
        zenMode = zenMode,
        theaterCockpitActive = theaterCockpitActive,
        anyOverlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused,
        imeVisible = imeVisible,
        composeHudFocused = composeHudFocused,
        isCameraDecoupled = isCameraDecoupled,
        chatMiniFeedExpanded = chatMiniFeedExpanded,
        hudEditLayoutMode = hudEditLayoutMode,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        diagnosticPickMode = diagnosticPickMode,
        onRequestViewportFocus = { requestViewportFocus(clearComposeFocus = true) },
        onReleaseViewportFocusToHud = { releaseViewportFocusToHud() },
        onRecenterCamera = { renderer.cameraRig.resetToDefault(host.session.bodyYawRadians) },
        onExitToChat = { releaseViewportFocusAndFocusChat() },
        onDismissChatMiniFeed = { chatMiniFeedExpanded = false },
        onDismissHudEditLayoutMode = { hudEditLayoutMode = false },
        onExitHud2dEditLayoutMode = { exitHud2dEditLayoutMode() },
        onDismissDiagnosticPickMode = { diagnosticPickMode = false },
    )

    LaunchedEffect(isActive, isInPip, anyOverlayOpen) {
        if (!isActive || isInPip || anyOverlayOpen) {
            dragAndStylusState.clearStylusHover()
            renderer.clearViewportHover()
            if (shouldCancelActiveTouchGestures(
                    isActive = isActive,
                    isInPip = isInPip,
                    anyOverlayOpen = anyOverlayOpen,
                    hudLoupeActive = hudLoupeActive,
                )
            ) {
                renderer.cancelActiveTouchGestures()
            }
        }
    }

    val suppressViewportTouches = hud2dEditLayoutMode && !zenMode
    val suppressViewportHover = !isActive || isInPip || anyOverlayOpen || suppressViewportTouches
    DisposableEffect(renderer) {
        onDispose {
            renderer.setViewportTouchSuppressed(false)
            renderer.setViewportHoverSuppressed(false)
        }
    }
    LaunchedEffect(renderer, suppressViewportTouches) {
        renderer.setViewportTouchSuppressed(suppressViewportTouches)
    }
    LaunchedEffect(renderer, surfaceViewRef, suppressViewportHover) {
        renderer.setViewportHoverSuppressed(suppressViewportHover)
        surfaceViewRef?.setViewportPointerSuppressed(suppressViewportHover)
    }

    val worldDropTarget = remember(renderer, host, worldSnackbarHost, ctx) {
        dragAndStylusState.createDropTarget(
            context = ctx,
            renderer = renderer,
            host = host,
            scope = scope,
            onFeedback = { message, isError ->
                performHaptic(if (isError) HapticEffect.REJECT else HapticEffect.CONFIRM)
                val snackbarHost = worldSnackbarHost
                if (snackbarHost != null) {
                    scope.launch {
                        val _ = snackbarHost.showSnackbar(message)
                    }
                }
            },
        )
    }

    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val effectiveViewportWidthDp = with(density) {
        (if (viewportWidthPx > 0) viewportWidthPx else windowContainerSize.width).toDp()
    }
    val effectiveViewportHeightDp = with(density) {
        (if (viewportHeightPx > 0) viewportHeightPx else windowContainerSize.height).toDp()
    }
    val dockedTrailingDrawerActive = !shouldUseDockedBottomSheet(
        viewportWidthDp = effectiveViewportWidthDp,
        viewportHeightDp = effectiveViewportHeightDp,
    ) &&
        shouldShowDockedViewportHost(
            zenMode = zenMode,
            hasSelectedPick = selectedPick != null,
            showSnapshotPreview = showSnapshotPreview,
            isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
            capturing360 = capturing360,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            activeTool = activeTool,
            camControlsExpanded = camControlsExpanded,
        )
    val overlayHorizontalAnchor = resolveWorldOverlayHorizontalAnchor(dockedTrailingDrawerActive)

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned {
                dragAndStylusState.viewportOriginInRoot = it.positionInRoot()
                if (it.size.width > 0 && it.size.width != viewportWidthPx) {
                    viewportWidthPx = it.size.width
                }
                if (it.size.height > 0 && it.size.height != viewportHeightPx) {
                    viewportHeightPx = it.size.height
                }
            }
            .dragAndDropTarget(
                shouldStartDragAndDrop = ExternalDragCoordinator::hasSupportedDragMimeType,
                target = worldDropTarget,
            ),
    ) {
        HudSharedMediaOffscreenHost(
            onHostChanged = onHudSharedMediaHostChanged,
            onHostReleased = onHudSharedMediaHostReleased,
        )
        WorldViewportSurface(boxScope = this)
        val showStandardWorldHud = isActive && !isInPip && !theaterCockpitActive
        if (showStandardWorldHud) {
            val isolationState = viewportOverlayIsolationState
            WorldViewportLabelsAndReticle(
                boxScope = this,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
            )
            if (shouldShowDofTapFocusReticleOverlay(
                    activeTool = activeTool,
                    dofEnabled = cinematicLook.dofEnabled,
                    isolationState = isolationState,
                )
            ) {
                val liveDofDist by renderer.liveDofFocusDistanceMeters.collectAsStateWithLifecycle()
                DofTapFocusReticleOverlay(
                    cinematicLook = cinematicLook,
                    tapFocusPickMode = dofTapFocusPickMode,
                    captureSlot = dofTapFocusCaptureSlot,
                    liveFocusDistanceMeters = liveDofDist,
                    onDoneTapFocus = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        dofTapFocusPickMode = false
                        dofTapFocusCaptureSlot = DofTapFocusCaptureSlot.ACTIVE
                    },
                    onToggleTrackSubject = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        val current = host.cinematicLook.value
                        val tapTarget = current.dofTapFocusTarget ?: return@DofTapFocusReticleOverlay
                        if (!tapTarget.isTrackableEntity) return@DofTapFocusReticleOverlay
                        val nextTracking = !(current.dofFocusMode == app.linkpoint.core.scene.DofFocusMode.TRACK_SUBJECT && tapTarget.trackSubject)
                        host.auroraWeather.updateCinematicLook(
                            current.copy(
                                dofFocusMode = if (nextTracking) {
                                    app.linkpoint.core.scene.DofFocusMode.TRACK_SUBJECT
                                } else {
                                    app.linkpoint.core.scene.DofFocusMode.LOCKED
                                },
                                dofFocusDistanceMeters = liveDofDist.coerceIn(
                                    app.linkpoint.core.scene.CinematicLook.TAP_FOCUS_MIN_DISTANCE_METERS,
                                    app.linkpoint.core.scene.CinematicLook.TAP_FOCUS_MAX_DISTANCE_METERS,
                                ),
                                dofTapFocusTarget = tapTarget.copy(trackSubject = nextTracking),
                                dofRackFocus = current.dofRackFocus.copy(activePull = null),
                            ),
                        )
                    },
                    safeAreaInsets = WindowInsets.safeDrawing,
                    shellOverlayInsets = shellOverlayInsets,
                    horizontalAnchor = overlayHorizontalAnchor,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (shouldShowBuildMarqueeOverlay(
                    activeTool = activeTool,
                    buildBoxSelectMode = buildBoxSelectMode,
                    buildCopySelectionMode = buildCopySelectionMode,
                    hasBuildMarqueeRect = buildMarqueeRect != null,
                    isolationState = isolationState,
                )
            ) {
                val marqueeSelectedCount = buildMultiSelectedIds.size.takeIf { it > 0 }
                    ?: if (buildStudioTarget?.first?.obj != null) 1 else 0
                BuildMarqueeOverlay(
                    marqueeRect = buildMarqueeRect,
                    boxSelectEnabled = buildBoxSelectMode,
                    copySelectionEnabled = buildCopySelectionMode,
                    selectedCount = marqueeSelectedCount,
                    horizontalAnchor = overlayHorizontalAnchor,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            WorldStandardHudOverlayHost(
                modifier = hudInsetModifier,
                keypadActive = keypadActive,
            )
            if (shouldShowHudPrecisionLoupeOverlay(
                    hudLoupeActive = hudLoupeActive,
                    isolationState = isolationState,
                )
            ) {
                HudPrecisionLoupeOverlay(
                    snapshotBitmap = hudLoupeSnapshotBitmap,
                    reticleX = hudLoupeX,
                    reticleY = hudLoupeY,
                    pinOnRelease = hudLoupePinOnRelease,
                    onTogglePinOnRelease = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        hudLoupePinOnRelease = !hudLoupePinOnRelease
                    },
                    safeAreaInsets = WindowInsets.safeDrawing,
                    shellOverlayInsets = shellOverlayInsets,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            WorldRadialAndCaptureOverlays(
                boxScope = this,
                shellOverlayInsets = shellOverlayInsets,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
            )
        }
        WorldTheaterAndSnapshotOverlays()
        dragAndStylusState.pendingExternalTextureDrop?.let { pendingDrop ->
            ExternalTextureDropConfirmationSheet(
                drop = pendingDrop,
                host = host,
                onDismiss = {
                    dragAndStylusState.clearPendingExternalTextureDrop(deleteFile = true)
                },
                onFeedback = { message, isError ->
                    performHaptic(if (isError) HapticEffect.REJECT else HapticEffect.CONFIRM)
                    val snackbarHost = worldSnackbarHost
                    if (snackbarHost != null) {
                        scope.launch {
                            val _ = snackbarHost.showSnackbar(message)
                        }
                    }
                },
            )
        }
        if (timelapseDimScreenActive) {
            val videoState by renderer.videoRecordingState.collectAsStateWithLifecycle()
            if (videoState.isRecording && videoState.isTimelapseMode) {
                TimelapseDimScreenOverlay(
                    videoRecordingState = videoState,
                    onWakeScreen = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        timelapseDimScreenDismissed = true
                    },
                    onStopCapture = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        renderer.stopVideoRecording(app.linkpoint.viewer.world.VideoStopReason.USER_STOPPED)
                    },
                    shellOverlayInsets = shellOverlayInsets,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

internal fun WorldScreenState.resolveDesktopCameraHudPlacementAndObstacles(
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    viewportMaxHeight: androidx.compose.ui.unit.Dp,
    isDesktopViewport: Boolean,
    isCompactPane: Boolean,
    isTabletViewport: Boolean,
    isNarrowActionStack: Boolean,
    joystickDiameter: androidx.compose.ui.unit.Dp,
    bottomSlots: WorldHudBottomSlots,
    extraHudPadH: androidx.compose.ui.unit.Dp,
    extraHudPadBottom: androidx.compose.ui.unit.Dp,
    dockedTrailingDrawerActive: Boolean,
    trailingDrawerClearance: androidx.compose.ui.unit.Dp,
    hudBottomClearance: androidx.compose.ui.unit.Dp,
    anyBottomSheetExpanded: Boolean,
    showArPassthroughHud: Boolean,
    activeTopBanner: TopCenterBannerKind?,
    keypadActive: Boolean,
    fontScale: Float,
    largeTypeEnabled: Boolean,
    densityTokens: ResolvedDensityTokens,
    topStripHeightDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    defaultSlotOccupancy: WorldHudDefaultSlotOccupancy = WorldHudDefaultSlotOccupancy.ALL_DEFAULT,
    isRtl: Boolean = false,
): Pair<DesktopCameraHudPlacement?, List<HudRect>> {
    if (!isDesktopViewport || zenMode || imeVisible || showArPassthroughHud) {
        return null to emptyList()
    }
    val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
    )
    val fallbackDesktopCameraHudWidthDp = desktopCameraHudFallback.panelWidthDp
    val fallbackDesktopCameraHudHeightDp = desktopCameraHudFallback.panelHeightDp
    val fallbackTaskbarWidthDp = desktopCameraHudFallback.taskbarToggleWidthDp
    val fallbackTaskbarHeightDp = desktopCameraHudFallback.taskbarToggleHeightDp
    val measuredDesktopCameraHudWidthDp = with(density) { desktopCameraHudWidthPx.toDp() }
    val measuredDesktopCameraHudHeightDp = with(density) { desktopCameraHudHeightPx.toDp() }
    val effectiveDesktopCameraHudWidthDp = if (measuredDesktopCameraHudWidthDp > 0.dp) {
        measuredDesktopCameraHudWidthDp
    } else {
        fallbackDesktopCameraHudWidthDp
    }
    val effectiveDesktopCameraHudHeightDp = if (measuredDesktopCameraHudHeightDp > 0.dp) {
        measuredDesktopCameraHudHeightDp
    } else {
        fallbackDesktopCameraHudHeightDp
    }
    val effectiveTaskbarWidthDp = with(density) { desktopCameraHudTaskbarWidthPx.toDp() }.let { measured ->
        if (measured > 0.dp) measured else fallbackTaskbarWidthDp
    }
    val effectiveTaskbarHeightDp = with(density) { desktopCameraHudTaskbarHeightPx.toDp() }.let { measured ->
        if (measured > 0.dp) measured else fallbackTaskbarHeightDp
    }
    val camFlyOnTrailingEdge = bottomSlots.camFlyHorizontalAlignment == Alignment.End
    val bottomEndClusterAtBottomEnd = defaultSlotOccupancy.isBottomEndClusterAtBottomEnd(camFlyOnTrailingEdge)
    val bottomEndClusterVisible = bottomEndClusterAtBottomEnd && if (camFlyOnTrailingEdge) {
        hudVisibility.showActionCluster || hud2dEditLayoutMode
    } else {
        shouldReserveMovementPadCluster(
            showMovementPadSetting = hudVisibility.showMovementPad,
            keypadActive = keypadActive,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
        )
    }
    val (fallbackPadWidth, fallbackPadHeight) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        isTabletViewport = isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val hasWornHud = displayedHud != null && rlvaCanShowHud
    val fallbackActionWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val fallbackActionHeight = computeActionClusterFallbackHeightDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val bannerActiveForDesktopHud = activeTopBanner != null
    val measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp() }
    val desktopMinimapClearance = computeMinimapAndBannerClearance(
        viewportWidthDp = maxWidth,
        viewportMaxHeightDp = viewportMaxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        measuredBannerHeight = measuredBannerHeightDp,
        isCompactPhone = isCompactPane,
        bannerActive = bannerActiveForDesktopHud,
        camFlyOnTrailingEdge = camFlyOnTrailingEdge,
        measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
        measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
        isNarrowActionStack = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        zenMode = zenMode,
        imeVisible = imeVisible,
        minimapScale = hudOverlayLayout.minimapScale,
        extraHorizontalInsetDp = extraHudPadH,
        minimapVisible = defaultSlotOccupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible),
        minimapPanned = miniMapState.isPanned,
        anyBottomSheetExpanded = anyBottomSheetExpanded,
        trailingDrawerClearance = trailingDrawerClearance,
        desktopCameraHudVisible = defaultSlotOccupancy.isDesktopCameraHudOccupyingDefaultSlot(desktopCameraHudVisible),
        measuredDesktopCameraHudHeight = measuredDesktopCameraHudHeightDp,
        extraBottomInsetDp = extraHudPadBottom,
        bottomEndClusterAtBottomEnd = bottomEndClusterAtBottomEnd,
        hasDesktopTaskbar = hasDesktopTaskbar,
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
        topStripHeightDp = topStripHeightDp,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        movementPadScale = hudOverlayLayout.movementPadScale,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = hasWornHud,
        hudAdjustActive = hudEditLayoutMode,
        isTabletViewport = isTabletViewport,
    )
    val minimapBounds = if (
        defaultSlotOccupancy.isMinimapOccupyingDefaultSlot(miniMapState.visible) &&
        !anyBottomSheetExpanded
    ) {
        computeDefaultMinimapBounds(
            viewportWidthDp = maxWidth,
            viewportHeightDp = maxHeight,
            minimapTopClearance = desktopMinimapClearance.minimapTopClearance,
            minimapBudget = desktopMinimapClearance.minimapBudget,
            extraHorizontalInsetDp = extraHudPadH,
            minimapEndPadding = densityTokens.listSpacing,
            sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
            isRtl = isRtl,
        )
    } else {
        null
    }
    val topBannerBounds = if (bannerActiveForDesktopHud) {
        computeTopBannerBounds(
            viewportWidthDp = maxWidth,
            hudTopClearance = hudTopClearance,
            topBannerLayout = desktopMinimapClearance.topBannerLayout,
            measuredBannerHeight = measuredBannerHeightDp,
            isRtl = isRtl,
        )
    } else {
        null
    }
    val placement = computeDesktopCameraHudPlacement(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        extraHorizontalInsetDp = extraHudPadH,
        extraBottomInsetDp = extraHudPadBottom,
        trailingDrawerClearance = trailingDrawerClearance,
        bottomEndClusterVisible = bottomEndClusterVisible,
        measuredBottomEndClusterHeight = if (camFlyOnTrailingEdge) {
            with(density) { actionClusterHeightPx.toDp() }
        } else {
            with(density) { movementPadHeightPx.toDp() }
        },
        fallbackBottomEndClusterHeight = if (camFlyOnTrailingEdge) {
            fallbackActionHeight
        } else {
            fallbackPadHeight
        },
        measuredBottomEndClusterWidth = if (camFlyOnTrailingEdge) {
            with(density) { actionClusterWidthPx.toDp() }
        } else {
            with(density) { movementPadWidthPx.toDp() }
        },
        fallbackBottomEndClusterWidth = if (camFlyOnTrailingEdge) {
            fallbackActionWidth
        } else {
            fallbackPadWidth
        },
        panelWidthDp = effectiveDesktopCameraHudWidthDp,
        panelHeightDp = effectiveDesktopCameraHudHeightDp,
        taskbarHeightDp = effectiveTaskbarHeightDp,
        hasDesktopTaskbar = hasDesktopTaskbar,
        minimapBounds = minimapBounds,
        topBannerBounds = topBannerBounds,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
        isRtl = isRtl,
    )
    val obstacles = computeDesktopCameraHudObstacleRects(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        placement = placement,
        desktopCameraHudVisible = defaultSlotOccupancy.isDesktopCameraHudOccupyingDefaultSlot(desktopCameraHudVisible),
        panelWidthDp = effectiveDesktopCameraHudWidthDp,
        panelHeightDp = effectiveDesktopCameraHudHeightDp,
        taskbarWidthDp = effectiveTaskbarWidthDp,
        taskbarHeightDp = effectiveTaskbarHeightDp,
        hasDesktopTaskbar = hasDesktopTaskbar,
        isRtl = isRtl,
    )
    return placement to obstacles
}

/**
 * Resolves `(hudBottomClearance, stackedHudBottomClearance, voiceCaptionsBottomLayout)` for [WorldScreenState].
 * Side clusters may sit inline with the bottom chat bar on short landscape viewports when
 * horizontal gutters fit (including the 220dp minimum center lane when voice captions are visible);
 * centered bottom bands always use `stackedHudBottomClearance`.
 */
internal fun WorldScreenState.resolveWorldHudBottomClearances(
    maxWidth: Dp,
    maxHeight: Dp,
    isNarrowActionStack: Boolean,
    isTabletViewport: Boolean,
    joystickDiameter: Dp,
    bottomSlots: WorldHudBottomSlots,
    chatBarVisible: Boolean,
    showChatBarContent: Boolean,
    voiceCaptionsVisible: Boolean,
    isCompactChatBar: Boolean,
    chatBarMaxWidth: Dp,
    chatBarMinHeight: Dp,
    extraHudPadH: Dp,
    extraHudPadBottom: Dp,
    trailingDrawerClearance: Dp,
    horizontalEdgePaddingDp: Dp = 8.dp + extraHudPadH,
    compactSpacing: Dp = 4.dp,
    microSpacing: Dp = 2.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    defaultSlotOccupancy: WorldHudDefaultSlotOccupancy = WorldHudDefaultSlotOccupancy.ALL_DEFAULT,
): Triple<Dp, Dp, VoiceCaptionsBottomLayout> {
    val chatBarInDefaultSlot = defaultSlotOccupancy.isChatBarOccupyingDefaultSlot(chatBarVisible)
    val showChatBarContentInDefaultSlot = defaultSlotOccupancy.isChatBarOccupyingDefaultSlot(showChatBarContent)
    val effectiveLiveCaptionHeightPx = computeEffectiveLiveCaptionBottomClearancePx(
        captionHeightPx = liveCaptionHeightPxState.intValue,
        offsetYPx = liveCaptionOffsetPxState.intValue,
    )
    val chatInputBarHeightPx = if (chatBarInDefaultSlot) chatInputBarHeightPxState.intValue else 0
    val persistentBottomChromeVisible = effectiveLiveCaptionHeightPx > 0 || chatInputBarHeightPx > 0
    val measuredBottomHudHeight = computeMeasuredBottomHudHeight(
        liveCaptionHeightDp = with(density) { effectiveLiveCaptionHeightPx.toDp() },
        chatInputBarHeightDp = with(density) { chatInputBarHeightPx.toDp() },
        extraBottomPadding = extraHudPadBottom,
    )
    val stackedHudBottomClearance = computeHudBottomClearance(
        measuredBottomHudHeight = measuredBottomHudHeight,
        bottomColumnVisible = chatBarInDefaultSlot || persistentBottomChromeVisible,
        extraBottomPadding = extraHudPadBottom,
        minBottomBarHeight = maxOf(HUD_MIN_BOTTOM_BAR_HEIGHT, chatBarMinHeight + 14.dp),
    )
    val (fallbackPadWidth, _) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        isTabletViewport = isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val fallbackActionWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = displayedHud != null && rlvaCanShowHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val rawPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else fallbackPadWidth
    val rawActionWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else fallbackActionWidth
    val (effectivePadWidth, effectiveActionWidth) = resolveBottomRowClusterWidthsDp(
        movementPadWidthDp = rawPadWidth,
        actionClusterWidthDp = rawActionWidth,
        occupancy = defaultSlotOccupancy,
    )
    val leftClusterWidth = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectivePadWidth else effectiveActionWidth
    val rightClusterWidth = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectiveActionWidth else effectivePadWidth
    val startEdgePad = maxOf(12.dp + extraHudPadH, sideToolbarStartClearanceDp)
    val endEdgePad = maxOf(12.dp + extraHudPadH, trailingDrawerClearance, sideToolbarEndClearanceDp)
    val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        chatBarVisible = chatBarInDefaultSlot,
        chatBarWidthDp = chatBarMaxWidth,
        leftClusterWidthDp = leftClusterWidth,
        rightClusterWidthDp = rightClusterWidth,
        startEdgePaddingDp = startEdgePad,
        endEdgePaddingDp = endEdgePad,
        minCenterLaneWidthDp = if (voiceCaptionsVisible) VOICE_CAPTIONS_INLINE_MIN_WIDTH else 0.dp,
    )
    val voiceCaptionsBottomLayout = computeVoiceCaptionsBottomLayout(
        viewportWidthDp = maxWidth,
        showChatBarContent = showChatBarContentInDefaultSlot,
        measuredChatChromeHeightDp = with(density) { chatInputBarHeightPx.toDp() },
        chatBarMinHeight = chatBarMinHeight,
        voiceCaptionsScale = hudOverlayLayout.voiceCaptionsScale,
        inlineBottomRow = inlineBottomRow,
        leftClusterWidthDp = leftClusterWidth,
        rightClusterWidthDp = rightClusterWidth,
        startEdgePaddingDp = startEdgePad,
        endEdgePaddingDp = endEdgePad,
        horizontalEdgePaddingDp = horizontalEdgePaddingDp,
        extraHudPadBottom = extraHudPadBottom,
        estimateTwoRowCompactChatBar = shouldEstimateTwoRowCompactChatBar(
            viewportWidthDp = maxWidth,
            chatBarMaxWidth = chatBarMaxWidth,
            chatBarMinHeight = chatBarMinHeight,
            isCompactChatBar = isCompactChatBar,
            horizontalEdgePaddingDp = horizontalEdgePaddingDp,
            microSpacing = microSpacing,
        ),
        compactSpacing = compactSpacing,
    )
    val hudBottomClearance = if (inlineBottomRow) {
        HUD_HIDDEN_BOTTOM_CLEARANCE + extraHudPadBottom
    } else {
        stackedHudBottomClearance
    }
    return Triple(hudBottomClearance, stackedHudBottomClearance, voiceCaptionsBottomLayout)
}
