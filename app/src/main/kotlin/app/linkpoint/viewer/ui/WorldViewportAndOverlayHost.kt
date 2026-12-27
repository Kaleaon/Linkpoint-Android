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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal fun shouldCancelActiveTouchGestures(
    isActive: Boolean,
    isInPip: Boolean,
    anyOverlayOpen: Boolean,
    hudLoupeActive: Boolean,
): Boolean = (!isActive || isInPip) || (anyOverlayOpen && !hudLoupeActive)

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
            legendOnly = true,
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
            onInvoke = { chatMiniFeedExpanded = false },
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
            onInvoke = { hudEditLayoutMode = false },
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
            onInvoke = { exitHud2dEditLayoutMode() },
        ),
        enabled = isActive && !isInPip && !zenMode && hud2dEditLayoutMode,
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
            var hudContainerOriginInWindow by remember { mutableStateOf(IntOffset.Zero) }
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .then(hudInsetModifier)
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
                val windowPosture = LocalWindowPosture.current
                val layoutDirection = LocalLayoutDirection.current
                val hudWindowClass = classifyLinkpointWindowClass(
                    widthDp = maxWidth.value,
                    heightDp = maxHeight.value,
                    posture = windowPosture,
                )
                val foldableSafePanes = remember(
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
                val isCompactPhone = hudWindowClass.isCompactPhone
                val isCompactHeight = maxHeight > 0.dp && maxHeight < HUD_SHORT_VIEWPORT_MAX_HEIGHT
                val isTabletViewport = hudWindowClass.useTabletHud
                val isNarrowActionStack = maxWidth < HUD_NARROW_ACTION_STACK_MAX_WIDTH
                val isCompactMinimap = maxWidth < HUD_COMPACT_MINIMAP_MAX_WIDTH
                val viewportMaxHeight = maxHeight
                val extraHudPadH = hudOverlayLayout.overlayExtraHorizontalInsetDp.dp
                val extraHudPadTop = hudOverlayLayout.overlayExtraTopInsetDp.dp
                val extraHudPadBottom = hudOverlayLayout.overlayExtraBottomInsetDp.dp +
                    LocalWorldHudExtraBottomClearance.current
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
                )
                val chatBarFontScale = currentEffectiveFontScale()
                val chatBarLook = LocalLinkpointLook.current
                val chatBarCompactThreshold = computeScaledChatBarCompactThresholdDp(
                    chatBarScale = hudOverlayLayout.chatBarScale,
                    densityTokens = chatBarLook.densityTokens,
                    isCommandPromptChrome = chatBarLook.isCommandPromptChrome,
                    hasRetroInputWell = chatBarLook.retroControlBevel.enabled,
                    fontScale = chatBarFontScale,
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
                val movementButtonSize = computeScaledTouchTargetDp(scale = hudOverlayLayout.movementPadScale)
                val movementSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.movementPadScale)
                val topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.topEssentialsScale)
                val topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.topEssentialsScale)
                val actionChipMinHeight = computeScaledTouchTargetDp(scale = hudOverlayLayout.actionClusterScale)
                val actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = hudOverlayLayout.actionClusterScale)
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
                    foldableSafePanes = foldableSafePanes,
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
                )
                val anyBottomSheetExpanded = camControlsExpanded ||
                    activeTool != ActiveWorldTool.NONE ||
                    pick != null ||
                    sharedMediaTarget != null ||
                    visualLensTarget != null ||
                    inspectAvatarAttachmentsTarget != null ||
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
                val active2dOrientation = Hud2dLayoutOrientation.fromViewport(
                    viewportWidthDp = maxWidth.value,
                    viewportHeightDp = maxHeight.value,
                )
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
                val macroStripFallbackDimensions = resolveHudMacroStripFallbackDimensions(
                    macroStripScale = hudOverlayLayout.macroStripScale,
                )
                val effectiveMacroStripHeightDp = resolveWorldInlineMacroStripHeightDp(
                    measuredMacroStripHeightDp = measuredMacroStripHeightDp,
                    macroStripScale = hudOverlayLayout.macroStripScale,
                )
                val buildFaceDropperVisible = buildFaceDropperActive && activeTool == ActiveWorldTool.BUILD_STUDIO
                val showMacroStripCandidate = shouldShowHudMacroStrip(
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
                    hasQuickTouchBanner = banner != null,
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
                    isOneHandedActive = effectiveOneHandedMode.isActive,
                    measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                )
                val macroStripBottomPadding = resolveHudMacroStripBottomPadding(
                    bottomCenterBandBottomPadding = bottomCenterBandBottomPadding,
                    isSeated = isSeated,
                )
                val macroStripTopClearance = if (activeTopBannerHeightDp > 0.dp) {
                    hudTopClearance + activeTopBannerHeightDp + HUD_SLOT_VERTICAL_GUTTER
                } else {
                    hudTopClearance
                }
                val hasCustomMacroStripPosition = hudOverlayLayout.clusterPositionFor(
                    Hud2dClusterId.MACRO_STRIP,
                    active2dOrientation,
                ) != null
                val hasMacroStripVerticalClearance = hasCustomMacroStripPosition ||
                    hasHudMacroStripVerticalClearance(
                        viewportHeightDp = maxHeight,
                        topClearanceDp = macroStripTopClearance,
                        macroStripBottomPaddingDp = macroStripBottomPadding,
                        macroStripHeightDp = effectiveMacroStripHeightDp,
                    )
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
                    hasQuickTouchBanner = banner != null,
                    buildFaceDropperActive = buildFaceDropperVisible,
                    hasVerticalClearance = hasMacroStripVerticalClearance,
                )
                if (!showMacroStrip) {
                    LaunchedEffect(showMacroStrip) {
                        macroStripWidthPx = 0
                        macroStripHeightPx = 0
                    }
                }
                val macroStripObstacleBounds = if (showMacroStrip) {
                    computeHudMacroStripBounds(
                        viewportWidthDp = maxWidth,
                        viewportHeightDp = maxHeight,
                        bottomPaddingDp = macroStripBottomPadding,
                        extraHudPadH = extraHudPadH,
                        trailingDrawerClearance = trailingDrawerClearance,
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
                val isDesktopViewport = isDesktopHudViewport(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                )
                val minimapFontScale = currentEffectiveFontScale()
                val minimapLargeTypeEnabled = LocalLargeTypeEnabled.current
                val minimapDensityTokens = LocalLinkpointLook.current.densityTokens
                val minimapTopStripHeightDp = LookResolver
                    .toolPanelChromeTokensFor(LocalLinkpointLayout.current.navChrome)
                    .topStripHeight
                val (desktopCameraHudPlacement, desktopCameraHudObstacles) = resolveDesktopCameraHudPlacementAndObstacles(
                    maxWidth = maxWidth,
                    maxHeight = maxHeight,
                    viewportMaxHeight = viewportMaxHeight,
                    isDesktopViewport = isDesktopViewport,
                    isCompactPhone = isCompactPhone,
                    isTabletViewport = isTabletViewport,
                    isNarrowActionStack = isNarrowActionStack,
                    joystickDiameter = joystickDiameter,
                    bottomSlots = bottomSlots,
                    extraHudPadH = extraHudPadH,
                    extraHudPadBottom = extraHudPadBottom,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    trailingDrawerClearance = trailingDrawerClearance,
                    hudBottomClearance = hudBottomClearance,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    showArPassthroughHud = showArPassthroughHud,
                    activeTopBanner = activeTopBanner,
                    keypadActive = keypadActive,
                    fontScale = minimapFontScale,
                    largeTypeEnabled = minimapLargeTypeEnabled,
                    densityTokens = minimapDensityTokens,
                    topStripHeightDp = minimapTopStripHeightDp,
                )

                LaunchedEffect(activeTopBanner) {
                    if (activeTopBanner == null) {
                        topBannerHeightPx = 0
                    }
                }
                val camFlyOnTrailingEdge = bottomSlots.camFlyHorizontalAlignment == Alignment.End
                val bottomEndClusterId = if (camFlyOnTrailingEdge) {
                    Hud2dClusterId.ACTION_CLUSTER
                } else {
                    Hud2dClusterId.MOVEMENT_PAD
                }
                val bottomEndClusterAtBottomEnd = isBottomClusterInBottomEndCorner(
                    customPosition = hudOverlayLayout.clusterPositionFor(bottomEndClusterId, active2dOrientation),
                )
                val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
                val showHopItineraryHud = !zenMode &&
                    !effectiveOneHandedMode.isActive &&
                    !anyBottomSheetExpanded &&
                    hudVisibility.showHopItinerary &&
                    hopItineraryState.isHudVisible
                val hopItineraryInDefaultSlot = showHopItineraryHud &&
                    !hud2dEditLayoutMode &&
                    hudOverlayLayout.clusterPositionFor(Hud2dClusterId.HOP_ITINERARY, active2dOrientation) == null
                val measuredHopItineraryHeightDp = (hud2dClusterSizesDp[Hud2dClusterId.HOP_ITINERARY]?.second ?: 0f).dp
                val perfLagStartPad = 8.dp + extraHudPadH
                val perfLagBelowTopEnd = !effectiveOneHandedMode.isActive && shouldOffsetPerfLagBelowTopEnd(
                    showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
                    viewportWidthDp = maxWidth,
                    topStartEndPadding = topStartEndPadding,
                    startPadding = perfLagStartPad,
                )
                val perfLagEndPaddingDp = if (perfLagBelowTopEnd || effectiveOneHandedMode.isActive) {
                    maxOf(8.dp + extraHudPadH, trailingDrawerClearance)
                } else {
                    topStartEndPadding
                }
                val perfLagAvailableWidthDp = if (perfLagBelowTopEnd || effectiveOneHandedMode.isActive) {
                    computeTopStartAvailableWidth(
                        viewportWidthDp = maxWidth,
                        topStartEndPadding = perfLagEndPaddingDp,
                        startPadding = perfLagStartPad,
                        perfOverlayScale = hudOverlayLayout.perfOverlayScale,
                    )
                } else {
                    topStartAvailableWidth
                }
                val perfLagCustom = !effectiveOneHandedMode.isActive &&
                    hudOverlayLayout.clusterPositionFor(Hud2dClusterId.PERF_LAG, active2dOrientation) != null
                val perfLagInDefaultSlot = !zenMode &&
                    !effectiveOneHandedMode.isActive &&
                    !hud2dEditLayoutMode &&
                    !perfLagCustom &&
                    hudVisibility.showPerformanceOverlays &&
                    (perfMonitorEnabled || showRenderStats || showLagMeter)
                val perfLagLeadingOcclusionWidthDp = if (perfLagInDefaultSlot) {
                    perfLagStartPad + perfLagAvailableWidthDp + HUD_SLOT_HORIZONTAL_GUTTER
                } else {
                    0.dp
                }
                val topBannerActiveInDefaultSlot = activeTopBanner != null && !effectiveOneHandedMode.isActive
                val minimapClearance = computeMinimapAndBannerClearance(
                    viewportWidthDp = maxWidth,
                    viewportMaxHeightDp = viewportMaxHeight,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
                    isCompactPhone = isCompactPhone,
                    bannerActive = topBannerActiveInDefaultSlot,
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
                    minimapVisible = miniMapState.visible,
                    minimapPanned = miniMapState.isPanned,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    trailingDrawerClearance = trailingDrawerClearance,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    desktopCameraHudVisible = desktopCameraHudVisible && !hud2dEditLayoutMode,
                    measuredDesktopCameraHudHeight = with(density) { desktopCameraHudHeightPx.toDp() },
                    extraBottomInsetDp = extraHudPadBottom,
                    bottomEndClusterAtBottomEnd = bottomEndClusterAtBottomEnd,
                    hasDesktopTaskbar = hasDesktopTaskbar,
                    measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                    oneHandedUtilityRailVisible = shouldShowOneHandedUtilityRail(
                        isOneHandedActive = effectiveOneHandedMode.isActive,
                        imeVisible = imeVisible,
                    ),
                    topSafePaneWidthDp = if (foldableSafePanes.isBookConstrained) {
                        foldableSafePanes.topPaneWidthDp
                    } else {
                        Dp.Unspecified
                    },
                    hopItineraryInDefaultSlot = hopItineraryInDefaultSlot,
                    measuredHopItineraryHeight = measuredHopItineraryHeightDp,
                    desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
                    fontScale = minimapFontScale,
                    largeTypeEnabled = minimapLargeTypeEnabled,
                    densityTokens = minimapDensityTokens,
                    leadingOcclusionWidthDp = perfLagLeadingOcclusionWidthDp,
                    topStripHeightDp = minimapTopStripHeightDp,
                )
                val perfLagTopOffsetDp = if (effectiveOneHandedMode.isActive) {
                    8.dp + extraHudPadTop
                } else {
                    computePerfLagTopOffsetDp(
                        showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
                        measuredTopEssentialsHeightDp = with(density) { topEssentialsHeightPx.toDp() },
                        measuredTopEndHeightDp = with(density) { topEndHudHeightPx.toDp() },
                        viewportWidthDp = maxWidth,
                        topStartEndPadding = topStartEndPadding,
                        startPadding = perfLagStartPad,
                        extraHudPadTop = extraHudPadTop,
                        clearTopCenterStack = perfLagInDefaultSlot && !minimapClearance.topBannerLayout.leadingClearedHorizontally,
                        hudTopClearanceDp = if (zenMode) computeHudTopClearance(0.dp) else hudTopClearance,
                        bannerActive = topBannerActiveInDefaultSlot,
                        measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp() },
                        hopItineraryActive = hopItineraryInDefaultSlot,
                        measuredHopItineraryHeightDp = measuredHopItineraryHeightDp,
                    )
                }
                val perfLagMaxHeightDp = computePerfOverlayMaxHeightDp(
                    viewportHeightDp = maxHeight,
                    topOffsetDp = if (perfLagCustom) 8.dp + extraHudPadTop else perfLagTopOffsetDp,
                    bottomClearanceDp = hudBottomClearance,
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
                    !effectiveOneHandedMode.isActive &&
                    activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT
                val mountHopItineraryCluster = showHopItineraryContent || allowSecondaryEditPlaceholders
                val showDesktopCameraHudContent = desktopCameraHudPlacement != null &&
                    desktopCameraHudVisible &&
                    !effectiveOneHandedMode.isActive
                val mountDesktopCameraHudCluster = showDesktopCameraHudContent ||
                    (allowSecondaryEditPlaceholders && desktopCameraHudPlacement != null)
                val showMacroStripContent = showMacroStrip && !effectiveOneHandedMode.isActive
                val mountMacroStripCluster = showMacroStripContent ||
                    shouldShowHudMacroStripPlaceholder(
                        zenMode = zenMode,
                        imeVisible = imeVisible,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                        effectiveOneHandedMode = effectiveOneHandedMode,
                        activeToolPresentationMode = activeTool.presentationMode,
                    )
                val desktopTaskbarOnlyObstacles = if (
                    desktopCameraHudPlacement != null &&
                    !hasDesktopTaskbar &&
                    !hud2dEditLayoutMode
                ) {
                    val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
                        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
                    )
                    computeDesktopCameraHudObstacleRects(
                        viewportWidthDp = maxWidth,
                        viewportHeightDp = maxHeight,
                        placement = desktopCameraHudPlacement,
                        desktopCameraHudVisible = false,
                        panelWidthDp = desktopCameraHudFallback.panelWidthDp,
                        panelHeightDp = desktopCameraHudFallback.panelHeightDp,
                        taskbarWidthDp = with(density) { desktopCameraHudTaskbarWidthPx.toDp() }.let { measured ->
                            if (measured > 0.dp) measured else desktopCameraHudFallback.taskbarToggleWidthDp
                        },
                        taskbarHeightDp = with(density) { desktopCameraHudTaskbarHeightPx.toDp() }.let { measured ->
                            if (measured > 0.dp) measured else desktopCameraHudFallback.taskbarToggleHeightDp
                        },
                        hasDesktopTaskbar = false,
                    )
                } else {
                    emptyList()
                }
                val baseInlineBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = showMovementPadForMode,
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
                    centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH,
                    isOneHandedActive = effectiveOneHandedMode.isActive,
                    measuredUtilityRailHeight = with(density) { oneHandedUtilityRailHeightPx.toDp() },
                )
                val maxSafeInlineBottomPadding = (maxHeight - 120.dp).coerceAtLeast(0.dp)
                val inlineBottomPadding = resolveWorldInlineSubViewBottomPadding(
                    baseBottomCenterPadding = baseInlineBottomPadding,
                    isSeated = isSeated,
                    hudMacroStripVisible = showMacroStrip,
                    macroStripBottomPadding = macroStripBottomPadding,
                    macroStripHeight = effectiveMacroStripHeightDp,
                ).coerceAtMost(maxSafeInlineBottomPadding)
                val effectiveInlineTopClearance = resolveWorldInlineTopClearance(
                    hudTopClearance = hudTopClearance,
                    minimapTopClearance = minimapClearance.minimapTopClearance,
                    activeTopBannerHeightDp = activeTopBannerHeightDp,
                    minimapVisible = miniMapState.visible,
                    minimapHeightDp = minimapClearance.minimapBudget.totalHeightDp,
                )
                val availableInlineVerticalClearance = computeWorldInlineAvailableVerticalClearance(
                    viewportHeightDp = maxHeight,
                    topClearanceDp = effectiveInlineTopClearance,
                    inlineBottomPaddingDp = inlineBottomPadding,
                )
                val hasInlineVerticalClearance = hasWorldInlineOverlayVerticalClearance(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                )
                val inlineGfxStripMode = resolveWorldInlineGfxStripMode(
                    availableVerticalClearanceDp = availableInlineVerticalClearance,
                )
                val showInlineSubViewOverlay = !isCompactWorldOverlayViewport(maxWidth, maxHeight) &&
                    shouldShowWorldInlineSubViewOverlay(
                        showInlineCamGfxOverlay = hudVisibility.showInlineCamGfxOverlay,
                        zenMode = zenMode,
                        isInPip = isInPip,
                        imeVisible = imeVisible,
                        anyOverlayOpen = anyOverlayOpen,
                        dockedViewportHostActive = dockedViewportHostActive,
                        hasSelectedPick = pick != null,
                        hasQuickTouchBanner = banner != null,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                        isOneHandedActive = effectiveOneHandedMode.isActive,
                        hudMacroStripVisible = showMacroStrip,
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
                    val inlineStartPad = LocalLinkpointDensity.current.screenPadding + extraHudPadH
                    val inlineEndPad = if (foldableSafePanes.isBookConstrained) {
                        inlineStartPad
                    } else {
                        maxOf(inlineStartPad, trailingDrawerClearance)
                    }
                    val inlinePaneWidthDp = if (foldableSafePanes.isConstrained) {
                        foldableSafePanes.bottomPaneWidthDp
                    } else {
                        maxWidth
                    }
                    val inlinePaneHeightDp = if (foldableSafePanes.isConstrained) {
                        foldableSafePanes.bottomPaneHeightDp
                    } else {
                        maxHeight
                    }
                    val inlinePaneLeftDp = if (foldableSafePanes.isConstrained) {
                        with(density) { foldableSafePanes.bottomSafePanePx.leftPx.toDp() }
                    } else {
                        0.dp
                    }
                    val inlinePaneTopDp = if (foldableSafePanes.isConstrained) {
                        foldableSafePanes.bottomPaneTopDp
                    } else {
                        0.dp
                    }
                    computeWorldInlineSubViewBounds(
                        viewportWidthDp = inlinePaneWidthDp,
                        viewportHeightDp = inlinePaneHeightDp,
                        bottomPaddingDp = inlineBottomPadding,
                        worldSubView = worldSubView,
                        gfxStripMode = inlineGfxStripMode,
                        startPaddingDp = inlineStartPad,
                        endPaddingDp = inlineEndPad,
                        measuredWidthDp = if (inlineSubViewWidthPx > 0) with(density) { inlineSubViewWidthPx.toDp() } else Dp.Unspecified,
                        measuredHeightDp = if (inlineSubViewHeightPx > 0) with(density) { inlineSubViewHeightPx.toDp() } else Dp.Unspecified,
                        paneLeftDp = inlinePaneLeftDp,
                        paneTopDp = inlinePaneTopDp,
                    )
                } else {
                    null
                }
                val inlineSubViewLayout = WorldInlineSubViewLayout(
                    visible = showInlineSubViewOverlay,
                    inlineBottomPadding = inlineBottomPadding,
                    effectiveInlineTopClearance = effectiveInlineTopClearance,
                    availableVerticalClearance = availableInlineVerticalClearance,
                    gfxStripMode = inlineGfxStripMode,
                    obstacleBounds = inlineSubViewObstacleBounds,
                )
                val extraFixedObstacles = if (inlineSubViewObstacleBounds != null) {
                    desktopTaskbarOnlyObstacles + inlineSubViewObstacleBounds
                } else {
                    desktopTaskbarOnlyObstacles
                }
                val active2dClusterLayout = solveActive2dClusterLayout(
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    anyBottomSheetExpanded = anyBottomSheetExpanded,
                    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                    chatBarVisible = chatBarVisible,
                    liveCaptionHeightPx = 0,
                    protectedTopEndBounds = protectedTopEndBounds,
                    trailingDrawerClearance = trailingDrawerClearance,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    imeBottomInsetDp = unconsumedHudImeBottomInsetDp,
                    activeTopBanner = activeTopBanner,
                    topBannerLayout = minimapClearance.topBannerLayout,
                    perfLagTopOffsetDp = perfLagTopOffsetDp,
                    perfLagEndPaddingDp = perfLagEndPaddingDp,
                    minimapTopClearanceDp = minimapClearance.minimapTopClearance,
                    hudBottomClearanceDp = hudBottomClearance,
                    extraHudPadH = extraHudPadH,
                    extraHudPadTop = extraHudPadTop,
                    extraHudPadBottom = extraHudPadBottom,
                    macroStripObstacleBounds = null,
                    extraFixedObstacles = extraFixedObstacles,
                    keypadActive = keypadActive,
                    desktopCameraHudActive = showDesktopCameraHudContent,
                    macroStripActive = showMacroStripContent,
                    voiceCaptionsActive = showLiveCaptionsOverlay,
                    hopItineraryActive = showHopItineraryContent,
                    desktopCameraHudEditEligible = desktopCameraHudPlacement != null,
                    voiceCaptionsSupported = liveCaptionState.supported,
                    voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
                )
                val resolved2dClusterPlacements = active2dClusterLayout.placements

                val oneHandedLayout = if (effectiveOneHandedMode.isActive) {
                    WorldHudSlotLayout.solveOneHandedSlots(
                        viewportWidthDp = maxWidth.value,
                        viewportHeightDp = maxHeight.value,
                        layoutSettings = hudOverlayLayout,
                        posture = LocalWindowPosture.current,
                        hud2dEditLayoutMode = hud2dEditLayoutMode,
                        useDpad = movementControlStyle == MovementControlStyle.DPAD,
                        isSeated = isSeated,
                        isGroundSitting = isGroundSitting,
                        isFlying = isFlying,
                        hasWornHud = displayedHud != null && rlvaCanShowHud,
                        hudAdjustActive = hudEditLayoutMode,
                        chatBarVisible = chatBarVisible,
                        bannerActive = activeTopBanner != null,
                        bannerHeightDp = with(density) { topBannerHeightPx.toDp() }.value.coerceAtLeast(HUD_MIN_TOP_BANNER_HEIGHT.value),
                        mcpKillSwitchVisible = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged,
                        zenMode = zenMode,
                        showTopEssentialsBar = hudVisibility.showTopEssentialsBar,
                        systemTopInsetDp = hudTopClearance.value,
                        systemBottomInsetDp = 0f,
                    )
                } else {
                    null
                }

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
                    minimapClearance = minimapClearance,
                    resolved2dClusterPlacements = resolved2dClusterPlacements,
                    hud2dDragPreviewContext = active2dClusterLayout.previewContext,
                    effectiveOneHandedMode = effectiveOneHandedMode,
                    oneHandedLayout = oneHandedLayout,
                    bottomCenterBandBottomPadding = bottomCenterBandBottomPadding,
                    showMacroStrip = showMacroStrip,
                    hudTapMacros = hudTapMacros,
                    activeTopBannerHeightDp = activeTopBannerHeightDp,
                    foldableSafePanes = foldableSafePanes,
                    inlineSubViewLayout = inlineSubViewLayout,
                    voiceCaptionsBottomLayout = voiceCaptionsBottomLayout,
                    perfLagLayout = perfLagLayout,
                )
                if (!zenMode && hud2dEditLayoutMode) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = hudOverlayLayout,
                        activeDragGuide = active2dDragGuide,
                        trailingDrawerClearanceDp = trailingDrawerClearance,
                        imeBottomInsetDp = unconsumedHudImeBottomInsetDp,
                    )
                }
                val radarSuppressed = resolveSoundRadarOverlaySuppressed(
                    zenMode = zenMode,
                    capturing360 = capturing360,
                    dockedViewportHostActive = dockedViewportHostActive,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                    showArPassthroughHud = showArPassthroughHud,
                    imeVisible = imeVisible,
                    anyOverlayOpen = anyOverlayOpen,
                )
                LaunchedEffect(host.soundController, radarSuppressed, effectiveShowEdgeVoiceCaptionPills) {
                    host.soundController.setRadarOverlaySuppressed(radarSuppressed)
                    host.soundController.setVoiceCaptionRadarActive(effectiveShowEdgeVoiceCaptionPills)
                }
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
                } else {
                    val soundRadarVisible = !radarSuppressed &&
                        (
                            audioSettings.isSoundRadarActive ||
                                effectiveShowEdgeVoiceCaptionPills ||
                                (hud2dEditLayoutMode && hudVisibility.showSoundRadar)
                            )
                    val soundRadarObstacles = if (soundRadarVisible) {
                        val hasWornHud = displayedHud != null && rlvaCanShowHud
                        val (fallbackPadW, fallbackPadH) = computeMovementPadFallbackSizeDp(
                            isNarrowToolbar = isNarrowActionStack,
                            useDpad = movementControlStyle == MovementControlStyle.DPAD,
                            autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
                            movementPadRevealed = movementPadRevealed,
                            joystickDiameterDp = joystickDiameter,
                            isTabletViewport = isTabletViewport,
                            movementPadScale = hudOverlayLayout.movementPadScale,
                        )
                        val effectivePadW = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp().value } else fallbackPadW.value
                        val effectivePadH = if (movementPadHeightPx > 0) with(density) { movementPadHeightPx.toDp().value } else fallbackPadH.value
                        val fallbackActionW = computeActionClusterFallbackWidthDp(
                            compactActionRows = isNarrowActionStack,
                            isSeated = isSeated,
                            isGroundSitting = isGroundSitting,
                            isFlying = isFlying,
                            hasWornHud = hasWornHud,
                            hudAdjustActive = hudEditLayoutMode,
                            actionClusterScale = hudOverlayLayout.actionClusterScale,
                        ).value
                        val fallbackActionH = computeActionClusterFallbackHeightDp(
                            compactActionRows = isNarrowActionStack,
                            isSeated = isSeated,
                            isGroundSitting = isGroundSitting,
                            isFlying = isFlying,
                            hasWornHud = hasWornHud,
                            hudAdjustActive = hudEditLayoutMode,
                            actionClusterScale = hudOverlayLayout.actionClusterScale,
                        ).value
                        val effectiveActionW = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp().value } else fallbackActionW
                        val effectiveActionH = if (actionClusterHeightPx > 0) with(density) { actionClusterHeightPx.toDp().value } else fallbackActionH
                        val radarTopBannerBounds = if (activeTopBanner != null && !effectiveOneHandedMode.isActive) {
                            computeTopBannerBounds(
                                viewportWidthDp = maxWidth,
                                hudTopClearance = hudTopClearance,
                                topBannerLayout = minimapClearance.topBannerLayout,
                                measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
                            )
                        } else {
                            null
                        }
                        val radarMinimapBounds = if (
                            miniMapState.visible &&
                            !anyBottomSheetExpanded &&
                            !dockedTrailingDrawerActive &&
                            !effectiveOneHandedMode.isActive
                        ) {
                            computeDefaultMinimapBounds(
                                viewportWidthDp = maxWidth,
                                viewportHeightDp = maxHeight,
                                minimapTopClearance = minimapClearance.minimapTopClearance,
                                minimapBudget = minimapClearance.minimapBudget,
                                extraHorizontalInsetDp = extraHudPadH,
                            )
                        } else {
                            null
                        }
                        val radarOneHandedGeometry = if (effectiveOneHandedMode.isActive) {
                            WorldHudSlotLayout.solveOneHandedSlots(
                                viewportWidthDp = maxWidth.value,
                                viewportHeightDp = maxHeight.value,
                                layoutSettings = hudOverlayLayout,
                                hud2dEditLayoutMode = hud2dEditLayoutMode,
                                useDpad = movementControlStyle == MovementControlStyle.DPAD,
                                isSeated = isSeated,
                                isGroundSitting = isGroundSitting,
                                isFlying = isFlying,
                                hasWornHud = hasWornHud,
                                hudAdjustActive = hudEditLayoutMode,
                                chatBarVisible = chatBarVisible,
                                bannerActive = activeTopBanner != null,
                                bannerHeightDp = maxOf(
                                    with(density) { topBannerHeightPx.toDp().value },
                                    HUD_MIN_TOP_BANNER_HEIGHT.value,
                                ),
                                zenMode = zenMode,
                            )
                        } else {
                            null
                        }
                        val perfLagMeasured = hud2dClusterSizesDp[Hud2dClusterId.PERF_LAG]
                        collectSoundRadarHudObstacles(
                            viewportWidthDp = maxWidth.value,
                            viewportHeightDp = maxHeight.value,
                            thumbstickPlacement = thumbstickPlacement,
                            effectiveOneHandedMode = effectiveOneHandedMode,
                            resolved2dClusterPlacements = resolved2dClusterPlacements,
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
                            perfLagVisible = hudVisibility.showPerformanceOverlays &&
                                (perfMonitorEnabled || showRenderStats || showLagMeter),
                            perfLagSizeDp = perfLagMeasured ?: (0f to 0f),
                            oneHandedGeometry = radarOneHandedGeometry,
                            macroStripBounds = macroStripObstacleBounds,
                            desktopCameraHudObstacles = desktopCameraHudObstacles,
                            topStartEndPaddingDp = topStartEndPadding.value,
                            perfLagTopOffsetDp = perfLagTopOffsetDp.value,
                            perfLagEndPaddingDp = perfLagEndPaddingDp.value,
                            minimapTopClearanceDp = minimapClearance.minimapTopClearance.value,
                            hudBottomClearanceDp = hudBottomClearance.value,
                            extraHudPadHDp = extraHudPadH.value,
                            extraHudPadTopDp = extraHudPadTop.value,
                            extraHudPadBottomDp = extraHudPadBottom.value,
                            trailingDrawerClearanceDp = trailingDrawerClearance.value,
                        )
                    } else {
                        emptyList()
                    }
                    SoundRadarOverlay(
                        blipsFlow = host.soundController.radarBlips,
                        visible = soundRadarVisible,
                        hudTopClearance = hudTopClearance,
                        hudBottomClearance = stackedHudBottomClearance,
                        extraHudPadH = extraHudPadH,
                        trailingDrawerClearance = trailingDrawerClearance,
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
                            modifier = Modifier.worldTextInputFocus(host.worldInput),
                        )
                    }
                }
                WorldDockedOverlayBand(boxScope = this, metrics = metrics)
                if (mountHopItineraryCluster) {
                    val hopItineraryTopPadding = computeHopItineraryTopClearance(
                        hudTopClearance = hudTopClearance,
                        bannerActive = activeTopBanner != null,
                        measuredBannerHeight = with(density) { topBannerHeightPx.toDp() },
                    )
                    val hopItineraryBaseStartPadding = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                    val hopItineraryStartPadding = maxOf(
                        hopItineraryBaseStartPadding,
                        minimapClearance.topBannerLayout.startPaddingDp,
                    )
                    val hopItineraryEndPadding = maxOf(
                        hopItineraryBaseStartPadding,
                        minimapClearance.topBannerLayout.endPaddingDp,
                        trailingDrawerClearance,
                    )
                    WorldHud2dClusterSlot(
                        boxScope = this,
                        metrics = metrics,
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
                        if (showHopItineraryContent) {
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveMaxWidth = if (isBookConstrained) {
                                minOf(
                                    minimapClearance.topBannerLayout.maxWidthDp,
                                    (overlayMetrics.paneWidthDp - hopItineraryBaseStartPadding * 2).coerceAtLeast(0.dp),
                                )
                            } else {
                                minimapClearance.topBannerLayout.maxWidthDp
                            }
                            HopItineraryHudPill(
                                itinerary = activeHopItinerary,
                                paused = hopItineraryState.activePaused,
                                collapsed = hopItineraryState.hudCollapsed,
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
                                    if (hopItineraryState.activePaused) {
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
                WorldModalToolSheetHost(boxScope = this, metrics = metrics)
                if (mountMacroStripCluster) {
                    WorldHud2dClusterSlot(
                        boxScope = this,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.MACRO_STRIP,
                        defaultAlignment = Alignment.BottomCenter,
                        hingeSafeVerticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                        hingePaneTestTag = "world_macro_strip_hinge_pane",
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val endPadding = if (isBookConstrained) {
                                HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                            } else {
                                maxOf(HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH, trailingDrawerClearance)
                            }
                            Modifier.padding(
                                start = HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH,
                                end = endPadding,
                                bottom = macroStripBottomPadding,
                            )
                        },
                    ) { _ ->
                        if (showMacroStripContent) {
                            HudMacroStripOverlay(
                                macros = hudTapMacros,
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
                if (mountDesktopCameraHudCluster) {
                    WorldHud2dClusterSlot(
                        boxScope = this,
                        metrics = metrics,
                        clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                        defaultAlignment = Alignment.BottomEnd,
                        defaultModeModifierProvider = { overlayMetrics ->
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val isTabletopConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.TABLETOP
                            val effectiveStartPadding = if (isBookConstrained) {
                                HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                            } else {
                                0.dp
                            }
                            val effectiveEndPadding = if (isBookConstrained) {
                                HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                            } else {
                                desktopCameraHudPlacement.panelEndPaddingDp
                            }
                            val effectiveBottomPadding = if (isTabletopConstrained) {
                                desktopCameraHudPlacement.panelBottomPaddingDp.coerceAtMost(
                                    (overlayMetrics.paneHeightDp - HUD_MIN_TOUCH_TARGET).coerceAtLeast(0.dp),
                                )
                            } else {
                                desktopCameraHudPlacement.panelBottomPaddingDp
                            }
                            Modifier.padding(
                                start = effectiveStartPadding,
                                end = effectiveEndPadding,
                                bottom = effectiveBottomPadding,
                            )
                        },
                    ) { overlayMetrics ->
                        if (showDesktopCameraHudContent) {
                            val isBookConstrained = overlayMetrics.isConstrained &&
                                overlayMetrics.postureKind == DevicePostureKind.BOOK
                            val effectiveStartPadding = if (isBookConstrained) {
                                HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                            } else {
                                0.dp
                            }
                            val effectiveEndPadding = if (isBookConstrained) {
                                HUD_BOTTOM_CLUSTER_EDGE_PADDING + extraHudPadH
                            } else {
                                desktopCameraHudPlacement.panelEndPaddingDp
                            }
                            val effectiveMaxWidthDp = if (overlayMetrics.isConstrained) {
                                minOf(
                                    desktopCameraHudPlacement.maxPanelWidthDp,
                                    (overlayMetrics.paneWidthDp - effectiveStartPadding - effectiveEndPadding).coerceAtLeast(0.dp),
                                )
                            } else {
                                desktopCameraHudPlacement.maxPanelWidthDp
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
                if (desktopCameraHudPlacement != null && !hud2dEditLayoutMode && !hasDesktopTaskbar) {
                    DesktopCameraHudTaskbarToggle(
                        visible = desktopCameraHudVisible,
                        onToggle = { onToggleDesktopCameraHud() },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = desktopCameraHudPlacement.taskbarEndPaddingDp,
                                bottom = desktopCameraHudPlacement.taskbarBottomPaddingDp,
                            ),
                        hudScale = hudOverlayLayout.desktopCameraHudScale,
                        onSizeMeasured = { widthPx, heightPx ->
                            desktopCameraHudTaskbarWidthPx = widthPx
                            desktopCameraHudTaskbarHeightPx = heightPx
                        },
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

private fun WorldScreenState.resolveDesktopCameraHudPlacementAndObstacles(
    maxWidth: androidx.compose.ui.unit.Dp,
    maxHeight: androidx.compose.ui.unit.Dp,
    viewportMaxHeight: androidx.compose.ui.unit.Dp,
    isDesktopViewport: Boolean,
    isCompactPhone: Boolean,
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
): Pair<DesktopCameraHudPlacement?, List<HudRect>> {
    if (!isDesktopViewport || zenMode || imeVisible) {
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
    val bottomEndClusterId = if (camFlyOnTrailingEdge) {
        Hud2dClusterId.ACTION_CLUSTER
    } else {
        Hud2dClusterId.MOVEMENT_PAD
    }
    val active2dOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = maxWidth.value,
        viewportHeightDp = maxHeight.value,
    )
    val bottomEndClusterAtBottomEnd = isBottomClusterInBottomEndCorner(
        customPosition = hudOverlayLayout.clusterPositionFor(bottomEndClusterId, active2dOrientation),
    )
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
    val bannerActiveForDesktopHud = !showArPassthroughHud && activeTopBanner != null
    val measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp() }
    val desktopMinimapClearance = computeMinimapAndBannerClearance(
        viewportWidthDp = maxWidth,
        viewportMaxHeightDp = viewportMaxHeight,
        hudTopClearance = hudTopClearance,
        hudBottomClearance = hudBottomClearance,
        measuredBannerHeight = measuredBannerHeightDp,
        isCompactPhone = isCompactPhone,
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
        minimapVisible = miniMapState.visible,
        minimapPanned = miniMapState.isPanned,
        anyBottomSheetExpanded = anyBottomSheetExpanded,
        trailingDrawerClearance = trailingDrawerClearance,
        desktopCameraHudVisible = desktopCameraHudVisible && !hud2dEditLayoutMode,
        measuredDesktopCameraHudHeight = measuredDesktopCameraHudHeightDp,
        extraBottomInsetDp = extraHudPadBottom,
        bottomEndClusterAtBottomEnd = bottomEndClusterAtBottomEnd,
        hasDesktopTaskbar = hasDesktopTaskbar,
        desktopCameraHudScale = hudOverlayLayout.desktopCameraHudScale,
        fontScale = fontScale,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = densityTokens,
        topStripHeightDp = topStripHeightDp,
    )
    val minimapBounds = if (
        !showArPassthroughHud &&
        miniMapState.visible &&
        !anyBottomSheetExpanded &&
        !dockedTrailingDrawerActive &&
        !hudOverlayLayout.clusterPositionsFor(active2dOrientation).containsKey(Hud2dClusterId.MINIMAP)
    ) {
        computeDefaultMinimapBounds(
            viewportWidthDp = maxWidth,
            viewportHeightDp = maxHeight,
            minimapTopClearance = desktopMinimapClearance.minimapTopClearance,
            minimapBudget = desktopMinimapClearance.minimapBudget,
            extraHorizontalInsetDp = extraHudPadH,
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
    )
    val obstacles = computeDesktopCameraHudObstacleRects(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        placement = placement,
        desktopCameraHudVisible = desktopCameraHudVisible,
        panelWidthDp = effectiveDesktopCameraHudWidthDp,
        panelHeightDp = effectiveDesktopCameraHudHeightDp,
        taskbarWidthDp = effectiveTaskbarWidthDp,
        taskbarHeightDp = effectiveTaskbarHeightDp,
        hasDesktopTaskbar = hasDesktopTaskbar,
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
): Triple<Dp, Dp, VoiceCaptionsBottomLayout> {
    val effectiveLiveCaptionHeightPx = computeEffectiveLiveCaptionBottomClearancePx(
        captionHeightPx = liveCaptionHeightPxState.intValue,
        offsetYPx = liveCaptionOffsetPxState.intValue,
    )
    val chatInputBarHeightPx = chatInputBarHeightPxState.intValue
    val persistentBottomChromeVisible = effectiveLiveCaptionHeightPx > 0 || chatInputBarHeightPx > 0
    val measuredBottomHudHeight = computeMeasuredBottomHudHeight(
        liveCaptionHeightDp = with(density) { effectiveLiveCaptionHeightPx.toDp() },
        chatInputBarHeightDp = with(density) { chatInputBarHeightPx.toDp() },
        extraBottomPadding = extraHudPadBottom,
    )
    val stackedHudBottomClearance = computeHudBottomClearance(
        measuredBottomHudHeight = measuredBottomHudHeight,
        bottomColumnVisible = chatBarVisible || persistentBottomChromeVisible,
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
    val effectivePadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else fallbackPadWidth
    val effectiveActionWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else fallbackActionWidth
    val leftClusterWidth = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectivePadWidth else effectiveActionWidth
    val rightClusterWidth = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectiveActionWidth else effectivePadWidth
    val startEdgePad = 12.dp + extraHudPadH
    val endEdgePad = maxOf(12.dp + extraHudPadH, trailingDrawerClearance)
    val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        chatBarVisible = chatBarVisible,
        chatBarWidthDp = chatBarMaxWidth,
        leftClusterWidthDp = leftClusterWidth,
        rightClusterWidthDp = rightClusterWidth,
        startEdgePaddingDp = startEdgePad,
        endEdgePaddingDp = endEdgePad,
        minCenterLaneWidthDp = if (voiceCaptionsVisible) VOICE_CAPTIONS_INLINE_MIN_WIDTH else 0.dp,
    )
    val voiceCaptionsBottomLayout = computeVoiceCaptionsBottomLayout(
        viewportWidthDp = maxWidth,
        showChatBarContent = showChatBarContent,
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
