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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.components.HapticEffect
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
    val hudInsetModifier = Modifier.worldHudOverlayInsetPadding(shellOverlayInsets)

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
                val bottomSlots = WorldHudSlotLayout.resolve(thumbstickPlacement)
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

                val resolved2dClusterPlacements = solveActive2dClusterPlacements(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    chatBarVisible = chatBarVisible,
                    liveCaptionHeightPx = liveCaptionHeightPxState.intValue,
                    protectedTopEndBounds = protectedTopEndBounds,
                    trailingDrawerClearance = trailingDrawerClearance,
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
                    imeBottomInsetDp = imeBottomInsetDp,
                    resolved2dClusterPlacements = resolved2dClusterPlacements,
                )
                if (!zenMode && hud2dEditLayoutMode) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = hudOverlayLayout,
                        activeDragGuide = active2dDragGuide,
                        trailingDrawerClearanceDp = trailingDrawerClearance,
                        imeBottomInsetDp = imeBottomInsetDp,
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
                    extraHudPadTop = extraHudPadTop,
                    extraHudPadBottom = extraHudPadBottom,
                    trailingDrawerClearance = trailingDrawerClearance,
                )
                WorldHudTopOverlay(boxScope = this, metrics = metrics)
                if (inputModeManager.inputMode != InputMode.Touch && !zenMode && !anyOverlayOpen) {
                    ViewportFocusModeHintPill(
                        hudFocused = composeHudFocused,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = hudTopClearance + extraHudPadTop + 6.dp)
                            .testTag("world_viewport_focus_mode_hint"),
                    )
                }
                WorldHudBottomControlsOverlay(boxScope = this, metrics = metrics)
                WorldDockedOverlayBand(boxScope = this, metrics = metrics)
                WorldModalToolSheetHost(boxScope = this, metrics = metrics)
                val isDesktopViewport = isDesktopHudViewport(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                )
                if (isDesktopViewport && !zenMode) {
                    val endOffset = 12.dp + extraHudPadH + trailingDrawerClearance
                    val taskbarBottomOffset = 6.dp + extraHudPadBottom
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
                                    end = endOffset,
                                    bottom = taskbarBottomOffset + DESKTOP_TASKBAR_HEIGHT + 8.dp,
                                ),
                        )
                    }
                    DesktopCameraHudTaskbarToggle(
                        visible = desktopCameraHudVisible,
                        onToggle = { onToggleDesktopCameraHud() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = endOffset,
                                bottom = taskbarBottomOffset,
                            ),
                    )
                }
            }
            WorldRadialAndCaptureOverlays(boxScope = this)
        }
        WorldTheaterAndSnapshotOverlays()
    }
}
