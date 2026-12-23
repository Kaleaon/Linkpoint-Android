package app.linkpoint.viewer.ui

import android.view.ViewGroup
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import kotlinx.coroutines.launch

internal fun resolveWorldHudSafeDrawingSides(
    shellOverlayInsets: PaddingValues,
    layoutDirection: LayoutDirection,
): WindowInsetsSides? {
    var sides: WindowInsetsSides? = null
    fun add(side: WindowInsetsSides) {
        sides = sides?.plus(side) ?: side
    }
    if (shellOverlayInsets.calculateStartPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.Start)
    }
    if (shellOverlayInsets.calculateTopPadding() <= 0.dp) {
        add(WindowInsetsSides.Top)
    }
    if (shellOverlayInsets.calculateEndPadding(layoutDirection) <= 0.dp) {
        add(WindowInsetsSides.End)
    }
    if (shellOverlayInsets.calculateBottomPadding() <= 0.dp) {
        add(WindowInsetsSides.Bottom)
    }
    return sides
}

@Composable
internal fun Modifier.worldHudOverlayInsetPadding(shellOverlayInsets: PaddingValues): Modifier {
    val safeDrawingSides = resolveWorldHudSafeDrawingSides(
        shellOverlayInsets = shellOverlayInsets,
        layoutDirection = LocalLayoutDirection.current,
    )
    return this
        .then(
            if (safeDrawingSides != null) {
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(safeDrawingSides))
            } else {
                Modifier
            },
        )
        .padding(shellOverlayInsets)
}

@Composable
internal fun WorldScreenState.WorldViewportAndOverlayHost(
    onHudSharedMediaHostChanged: (ViewGroup) -> Unit,
    onHudSharedMediaHostReleased: (ViewGroup) -> Unit,
) {
    val shellOverlayInsets = LocalShellOverlayInsets.current
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val hudInsetModifier = Modifier.worldHudOverlayInsetPadding(shellOverlayInsets)
    val worldSoftKeyHudLabel = stringResource(R.string.world_soft_key_hud)
    val worldSoftKeyMoveLabel = stringResource(R.string.world_soft_key_move)
    val worldSoftKeySelectLabel = stringResource(R.string.shell_soft_key_select)
    val worldSoftKeyBackLabel = stringResource(R.string.shell_soft_key_back)

    RegisterSoftKeys(
        left = if (composeHudFocused) {
            SoftKeyAction(
                label = worldSoftKeyMoveLabel,
                onInvoke = { requestViewportFocus(clearComposeFocus = true) },
            )
        } else {
            SoftKeyAction(
                label = worldSoftKeyHudLabel,
                onInvoke = { releaseViewportFocusToHud() },
            )
        },
        center = SoftKeyAction(
            label = worldSoftKeySelectLabel,
            enabled = false,
            onInvoke = {},
        ),
        right = SoftKeyAction(
            label = worldSoftKeyBackLabel,
            onInvoke = {
                haltWorldInputs()
                onFocusChat()
            },
        ),
        enabled = shouldEnableWorldSoftKeys(
            isActive = isActive,
            isInPip = isInPip,
            theaterCockpitActive = theaterCockpitActive,
            anyOverlayOpen = anyOverlayOpen,
            textInputFocused = textInputFocused,
            imeVisible = imeVisible,
        ),
    )

    LaunchedEffect(isActive, isInPip, anyOverlayOpen) {
        if (!isActive || isInPip || anyOverlayOpen) {
            dragAndStylusState.clearStylusHover()
        }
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

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { dragAndStylusState.viewportOriginInRoot = it.positionInRoot() }
            .dragAndDropTarget(
                shouldStartDragAndDrop = InventoryDragPayload::hasInventoryMimeType,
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
            WorldViewportLabelsAndReticle(boxScope = this)
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .then(hudInsetModifier)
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
                val hudWindowClass = classifyLinkpointWindowClass(
                    widthDp = maxWidth.value,
                    heightDp = maxHeight.value,
                    posture = LocalWindowPosture.current,
                )
                val isCompactPhone = hudWindowClass.isCompactPhone
                val isCompactHeight = maxHeight > 0.dp && maxHeight < HUD_SHORT_VIEWPORT_MAX_HEIGHT
                val isTabletViewport = hudWindowClass.useTabletHud
                val isNarrowActionStack = maxWidth < HUD_NARROW_ACTION_STACK_MAX_WIDTH
                val isCompactMinimap = maxWidth < HUD_COMPACT_MINIMAP_MAX_WIDTH
                val isCompactChatBar = maxWidth < HUD_COMPACT_CHAT_BAR_MAX_WIDTH
                val viewportMaxHeight = maxHeight
                val extraHudPadH = hudOverlayLayout.overlayExtraHorizontalInsetDp.dp
                val extraHudPadTop = hudOverlayLayout.overlayExtraTopInsetDp.dp
                val extraHudPadBottom = hudOverlayLayout.overlayExtraBottomInsetDp.dp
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
                val movementButtonSize = computeScaledTouchTargetDp(scale = hudOverlayLayout.movementPadScale)
                val movementSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.movementPadScale)
                val topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.topEssentialsScale)
                val topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.topEssentialsScale)
                val actionChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.actionClusterScale)
                val actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.actionClusterScale)
                val chatBarMaxWidth = computeChatBarMaxWidthDp(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    scale = hudOverlayLayout.chatBarScale,
                    extraHorizontalInsetDp = extraHudPadH,
                )
                val chatBarMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.chatBarScale)
                val effectiveOneHandedMode = resolveEffectiveOneHandedHudMode(
                    requestedMode = hudOverlayLayout.oneHandedMode,
                    windowClass = hudWindowClass,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                )
                val bottomSlots = WorldHudSlotLayout.resolve(thumbstickPlacement, effectiveOneHandedMode)
                val pick = selectedPick
                val banner = quickTouchBanner
                val dockedViewportHostActive = !zenMode &&
                    pick == null &&
                    !showSnapshotPreview &&
                    (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT || camControlsExpanded)
                val dockedHostLayout = computeDockedToolHostLayout(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    hudTopClearance = hudTopClearance,
                    extraTopPadding = extraHudPadTop,
                    extraHorizontalPadding = extraHudPadH,
                    extraBottomPadding = extraHudPadBottom,
                    expandedFullWidth = activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded,
                )
                val dockedTrailingDrawerActive = dockedViewportHostActive &&
                    dockedHostLayout.placement == DockedToolHostPlacement.TRAILING_SIDE_DRAWER
                val trailingDrawerClearance = if (dockedTrailingDrawerActive) {
                    dockedHostLayout.trailingReservedWidthDp
                } else {
                    0.dp
                }
                val topStartAvailableWidth = computeTopStartAvailableWidth(
                    viewportWidthDp = maxWidth,
                    topStartEndPadding = maxOf(topStartEndPadding, trailingDrawerClearance),
                    perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                )
                val chatBarVisible = !zenMode && pick == null && hudVisibility.showBottomChatBar
                val (hudBottomClearance, stackedHudBottomClearance) = resolveWorldHudBottomClearances(
                    maxWidth = maxWidth,
                    maxHeight = maxHeight,
                    isNarrowActionStack = isNarrowActionStack,
                    isTabletViewport = isTabletViewport,
                    joystickDiameter = joystickDiameter,
                    bottomSlots = bottomSlots,
                    chatBarVisible = chatBarVisible,
                    chatBarMaxWidth = chatBarMaxWidth,
                    chatBarMinHeight = chatBarMinHeight,
                    extraHudPadH = extraHudPadH,
                    extraHudPadBottom = extraHudPadBottom,
                    trailingDrawerClearance = trailingDrawerClearance,
                )
                val anyBottomSheetExpanded = camControlsExpanded ||
                    activeTool != ActiveWorldTool.NONE ||
                    pick != null ||
                    sharedMediaTarget != null ||
                    visualLensTarget != null ||
                    quickBuyTarget != null ||
                    chatMiniFeedExpanded

                val protectedTopEndBounds = computeProtectedTopEndBounds(
                    viewportWidthDp = maxWidth,
                    measuredTopEndWidthDp = with(density) { topEndHudWidthPx.toDp() },
                    measuredTopEndHeightDp = with(density) { topEndHudHeightPx.toDp() },
                    extraHorizontalPadding = extraHudPadH,
                    extraTopPadding = extraHudPadTop,
                )

                // Outer BoxWithConstraints already applies WindowInsets.safeDrawing (which consumes
                // WindowInsets.ime under edge-to-edge + adjustResize), so maxHeight already excludes
                // the soft keyboard. Pass 0.dp to avoid double-subtracting the IME inset.
                val unconsumedHudImeBottomInsetDp = 0.dp
                val showArPassthroughHud = cameraPassthroughState.active &&
                    !zenMode &&
                    !anyBottomSheetExpanded &&
                    !showSnapshotPreview &&
                    !hud2dEditLayoutMode &&
                    !hudEditLayoutMode
                val hudTapMacros by host.hudTapMacros.collectAsStateWithLifecycle()
                val hudMacroStripVisible by host.hudMacroStripVisible.collectAsStateWithLifecycle()
                val dockedBottomSheetActive = dockedViewportHostActive && !dockedTrailingDrawerActive
                val showMacroStrip = shouldShowHudMacroStrip(
                    zenMode = zenMode,
                    anyOverlayOpen = anyOverlayOpen,
                    hudLoupeActive = hudLoupeActive,
                    hudMacroStripVisible = hudMacroStripVisible,
                    hasMacros = hudTapMacros.isNotEmpty(),
                    recordModeEnabled = hudMacroRecordModeEnabled,
                    imeVisible = imeVisible,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    showArPassthroughHud = showArPassthroughHud,
                    hasSelectedPick = pick != null,
                    dockedBottomSheetActive = dockedBottomSheetActive,
                )
                if (!showMacroStrip) {
                    LaunchedEffect(showMacroStrip) {
                        macroStripWidthPx = 0
                        macroStripHeightPx = 0
                    }
                }
                val measuredMacroStripWidthDp = if (macroStripWidthPx > 0) {
                    with(density) { macroStripWidthPx.toDp() }
                } else {
                    Dp.Unspecified
                }
                val measuredMacroStripHeightDp = if (macroStripHeightPx > 0) {
                    with(density) { macroStripHeightPx.toDp() }
                } else {
                    Dp.Unspecified
                }
                val bottomCenterBandWidth = if (showMacroStrip) {
                    val macroWidth = if (measuredMacroStripWidthDp != Dp.Unspecified) {
                        measuredMacroStripWidthDp
                    } else {
                        HUD_MACRO_STRIP_MAX_WIDTH
                    }
                    maxOf(HUD_STAND_BUTTON_WIDTH, macroWidth)
                } else {
                    HUD_STAND_BUTTON_WIDTH
                }
                val bottomCenterBandBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = shouldShowWorldMovementPadOverlay(
                        showMovementPadSetting = hudVisibility.showMovementPad,
                        keypadActive = keypadActive,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                    ),
                    showActionCluster = hudVisibility.showActionCluster,
                    hudOverlayLayout = hudOverlayLayout,
                    isNarrowActionStack = isNarrowActionStack,
                    useDpad = movementControlStyle == MovementControlStyle.DPAD,
                    autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
                    movementPadRevealed = movementPadRevealed,
                    joystickDiameter = joystickDiameter,
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    isCompactPhone = isCompactPhone,
                    imeVisible = imeVisible,
                    isSeated = isSeated,
                    isGroundSitting = isGroundSitting,
                    isFlying = isFlying,
                    hasWornHud = displayedHud != null && rlvaCanShowHud,
                    hudAdjustActive = hudEditLayoutMode,
                    actionChipMinHeight = actionChipMinHeight,
                    hudBottomClearance = stackedHudBottomClearance,
                    measuredMovementPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else Dp.Unspecified,
                    measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
                    measuredActionClusterWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else Dp.Unspecified,
                    measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
                    extraHudPadH = extraHudPadH,
                    trailingDrawerClearance = trailingDrawerClearance,
                    centerBandWidth = bottomCenterBandWidth,
                )
                val macroStripObstacleBounds = if (showMacroStrip) {
                    computeHudMacroStripBounds(
                        viewportWidthDp = maxWidth,
                        viewportHeightDp = maxHeight,
                        bottomPaddingDp = bottomCenterBandBottomPadding,
                        extraHudPadH = extraHudPadH,
                        trailingDrawerClearance = trailingDrawerClearance,
                        measuredWidthDp = measuredMacroStripWidthDp,
                        measuredHeightDp = measuredMacroStripHeightDp,
                    )
                } else {
                    null
                }

                val resolved2dClusterPlacements = solveActive2dClusterPlacements(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    chatBarVisible = chatBarVisible,
                    liveCaptionHeightPx = liveCaptionHeightPxState.intValue,
                    protectedTopEndBounds = protectedTopEndBounds,
                    trailingDrawerClearance = trailingDrawerClearance,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    imeBottomInsetDp = unconsumedHudImeBottomInsetDp,
                    macroStripObstacleBounds = macroStripObstacleBounds,
                    keypadActive = keypadActive,
                )

                val metrics = WorldHudLayoutMetrics(
                    maxWidth = maxWidth,
                    maxHeight = maxHeight,
                    isCompactPhone = isCompactPhone,
                    isCompactHeight = isCompactHeight,
                    isTabletViewport = isTabletViewport,
                    isNarrowActionStack = isNarrowActionStack,
                    isCompactMinimap = isCompactMinimap,
                    isCompactChatBar = isCompactChatBar,
                    viewportMaxHeight = viewportMaxHeight,
                    joystickDiameter = joystickDiameter,
                    dpadButtonSize = dpadButtonSize,
                    movementButtonSize = movementButtonSize,
                    movementSpacing = movementSpacing,
                    topEssentialsChipMinHeight = topEssentialsChipMinHeight,
                    topEssentialsSpacing = topEssentialsSpacing,
                    actionChipMinHeight = actionChipMinHeight,
                    actionSpacing = actionSpacing,
                    chatBarMaxWidth = chatBarMaxWidth,
                    chatBarMinHeight = chatBarMinHeight,
                    minimapScale = hudOverlayLayout.minimapScale,
                    bottomSlots = bottomSlots,
                    pick = pick,
                    banner = banner,
                    extraHudPadH = extraHudPadH,
                    extraHudPadTop = extraHudPadTop,
                    extraHudPadBottom = extraHudPadBottom,
                    dockedViewportHostActive = dockedViewportHostActive,
                    dockedHostLayout = dockedHostLayout,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    trailingDrawerClearance = trailingDrawerClearance,
                    topStartAvailableWidth = topStartAvailableWidth,
                    chatBarVisible = chatBarVisible,
                    hudBottomClearance = hudBottomClearance,
                    bottomCenterClearance = stackedHudBottomClearance,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    protectedTopEndBounds = protectedTopEndBounds,
                    imeBottomInsetDp = unconsumedHudImeBottomInsetDp,
                    resolved2dClusterPlacements = resolved2dClusterPlacements,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    bottomCenterBandBottomPadding = bottomCenterBandBottomPadding,
                    showMacroStrip = showMacroStrip,
                    hudTapMacros = hudTapMacros,
                )
                if (!zenMode && hud2dEditLayoutMode) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = hudOverlayLayout,
                        activeDragGuide = active2dDragGuide,
                        trailingDrawerClearanceDp = trailingDrawerClearance,
                        imeBottomInsetDp = unconsumedHudImeBottomInsetDp,
                    )
                }
                val radarSuppressed = zenMode || capturing360 || dockedViewportHostActive
                LaunchedEffect(host.soundController, radarSuppressed) {
                    host.soundController.setRadarOverlaySuppressed(radarSuppressed)
                }
                SoundRadarOverlay(
                    blipsFlow = host.soundController.radarBlips,
                    visible = !radarSuppressed && audioSettings.isSoundRadarActive,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = stackedHudBottomClearance,
                    extraHudPadH = extraHudPadH,
                    trailingDrawerClearance = trailingDrawerClearance,
                )
                if (showArPassthroughHud) {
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
                        onSelectCaptureMode = { phototoolsCaptureMode = it },
                        onShutterClick = ::triggerArPassthroughShutter,
                    )
                } else {
                    val effectiveCanShowHuds = SharedHudControlCoordinator.canShowHuds(
                        rlvaCanShowHud = rlvaCanShowHud,
                        cameraMode = camMode,
                        showHudsInMouselook = showHudsInMouselook,
                    )
                    val activeQuotaAlert by host.landWatchdog.activeQuotaAlert.collectAsStateWithLifecycle()
                    val activeTopBanner = resolveActiveTopBanner(
                        effectiveCanShowHuds = effectiveCanShowHuds,
                        activeQuotaAlert = activeQuotaAlert,
                    )
                    WorldHudTopOverlay(
                        boxScope = this,
                        metrics = metrics,
                        effectiveCanShowHuds = effectiveCanShowHuds,
                        activeTopBanner = activeTopBanner,
                        activeQuotaAlert = activeQuotaAlert,
                    )
                    WorldViewportFocusModeHintSlot(
                        isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                        zenMode = zenMode,
                        anyOverlayOpen = anyOverlayOpen,
                        activeTopBanner = activeTopBanner,
                        hudFocused = composeHudFocused,
                        hudTopClearance = hudTopClearance,
                    )
                    WorldHudBottomControlsOverlay(boxScope = this, metrics = metrics)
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
                        )
                    }
                }
                WorldDockedOverlayBand(boxScope = this, metrics = metrics)
                WorldModalToolSheetHost(boxScope = this, metrics = metrics)
                val isDesktopViewport = isDesktopHudViewport(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                )
                if (isDesktopViewport && !zenMode && !imeVisible) {
                    val camFlyOnTrailingEdge = bottomSlots.camFlyHorizontalAlignment == Alignment.End
                    val bottomEndClusterVisible = if (camFlyOnTrailingEdge) {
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
                    val fallbackActionWidth = (
                        computeActionClusterFallbackWidthDp(
                            compactActionRows = isNarrowActionStack,
                            isSeated = isSeated,
                            isGroundSitting = isGroundSitting,
                            isFlying = isFlying,
                            hasWornHud = hasWornHud,
                            hudAdjustActive = hudEditLayoutMode,
                        ).value * hudOverlayLayout.actionClusterScale
                        ).dp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
                    val fallbackActionHeight = computeActionClusterFallbackHeightDp(
                        compactActionRows = isNarrowActionStack,
                        isSeated = isSeated,
                        isGroundSitting = isGroundSitting,
                        isFlying = isFlying,
                        hasWornHud = hasWornHud,
                        hudAdjustActive = hudEditLayoutMode,
                        actionClusterScale = hudOverlayLayout.actionClusterScale,
                    )
                    val desktopCameraHudPlacement = computeDesktopCameraHudPlacement(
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
                    )
                    if (desktopCameraHudVisible) {
                        DesktopCameraHud(
                            camMode = camMode,
                            onAction = { action ->
                                applyDesktopCameraHudAction(
                                    cameraRig = renderer.cameraRig,
                                    action = action,
                                    avatarYawRadians = host.session.bodyYawRadians,
                                )
                            },
                            onClose = { onDismissDesktopCameraHud() },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = desktopCameraHudPlacement.panelEndPaddingDp,
                                    bottom = desktopCameraHudPlacement.panelBottomPaddingDp,
                                ),
                        )
                    }
                    DesktopCameraHudTaskbarToggle(
                        visible = desktopCameraHudVisible,
                        onToggle = { onToggleDesktopCameraHud() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = desktopCameraHudPlacement.taskbarEndPaddingDp,
                                bottom = desktopCameraHudPlacement.taskbarBottomPaddingDp,
                            ),
                    )
                }
            }
            WorldRadialAndCaptureOverlays(boxScope = this)
            if (hudLoupeActive) {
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
        }
        WorldTheaterAndSnapshotOverlays()
    }
}
