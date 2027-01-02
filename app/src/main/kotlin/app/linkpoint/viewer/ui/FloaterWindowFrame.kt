package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LcarsDecorativeText
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.isWin95SharpBevelChrome
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveWin95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.themedInteractiveStateOverlay
import app.linkpoint.viewer.ui.components.themedPointerHoverIcon
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

/**
 * Overlapping desktop floating window frame matching `FloatersDesktop.jsx` and `FloaterWindow.jsx`.
 *
 * Supports pointer drag on the titlebar, bottom-right pointer resize handle, keyboard move/resize,
 * z-order elevation on pointer down or focus, double-click shade rollup, minimize, and close, while
 * consuming all pointer events so interacting with a floater never rotates the 3D world behind it.
 */
@Composable
internal fun FloaterWindowFrame(
    panelId: String,
    title: String,
    rect: LpRect,
    viewport: LpViewport,
    stackIndex: Int,
    isFocused: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onResetRect: (() -> Unit)? = null,
    onTransientRectChange: ((LpRect) -> Unit)? = null,
    onRectCommit: (() -> Unit)? = null,
    focusRequester: FocusRequester = remember(panelId) { FocusRequester() },
    onComposeFocusChanged: ((Boolean) -> Unit)? = null,
    titleBarExtraAction: (@Composable () -> Unit)? = null,
    onPopOutToWindow: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val currentRect by rememberUpdatedState(rect)
    val currentViewport by rememberUpdatedState(viewport)
    val currentShaded by rememberUpdatedState(shaded)
    val currentOnFocus by rememberUpdatedState(onFocus)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    val currentOnResetRect by rememberUpdatedState(onResetRect)
    val currentOnTransientRectChange by rememberUpdatedState(onTransientRectChange)
    val currentOnRectCommit by rememberUpdatedState(onRectCommit)
    val currentOnToggleShade by rememberUpdatedState(onToggleShade)
    val currentOnMinimise by rememberUpdatedState(onMinimise)
    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnComposeFocusChanged by rememberUpdatedState(onComposeFocusChanged)
    var hasComposeFocus by remember(panelId) { mutableStateOf(false) }
    var geometryPopoverOpen by remember(panelId) { mutableStateOf(false) }
    var shouldRestoreGeometryTriggerFocus by remember(panelId) { mutableStateOf(false) }
    val geometryTriggerFocusRequester = remember(panelId) { FocusRequester() }
    var overflowMenuOpen by remember(panelId) { mutableStateOf(false) }
    var shouldRestoreOverflowTriggerFocus by remember(panelId) { mutableStateOf(false) }
    val overflowTriggerFocusRequester = remember(panelId) { FocusRequester() }
    val hasEffectiveFocus = hasComposeFocus || overflowMenuOpen || geometryPopoverOpen
    var lastReportedFocus by remember(panelId) { mutableStateOf(false) }
    var wasFocusedBeforeShade by remember(panelId) { mutableStateOf(false) }

    SideEffect {
        if (!shaded) {
            wasFocusedBeforeShade = hasEffectiveFocus
        }
        if (lastReportedFocus != hasEffectiveFocus) {
            lastReportedFocus = hasEffectiveFocus
            currentOnComposeFocusChanged?.invoke(hasEffectiveFocus)
        }
    }

    LaunchedEffect(shaded) {
        if (shaded && wasFocusedBeforeShade && !hasComposeFocus) {
            val _ = runCatching { focusRequester.requestFocus() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    DisposableEffect(panelId) {
        onDispose {
            if (lastReportedFocus) {
                lastReportedFocus = false
                hasComposeFocus = false
                currentOnComposeFocusChanged?.invoke(false)
            }
        }
    }

    val chrome = look.resolveFloaterChrome(isActive = isFocused, isShaded = shaded)
    val isSharpBevel = !chrome.isWinampClassicChrome && (LookResolver.isSharpBevel(layout) || chrome.isBevelFrame)
    val sharpBevelFrameInset = resolveFloaterSharpBevelFrameInset(
        look = look,
        layout = layout,
        isSharpBevel = isSharpBevel,
    )
    val minTouchTarget = look.densityTokens.minTouchTarget
    val elbowBadgeHorizontalPadding = look.lcars.headerHorizontalPadding
    val elbowBadgeLayout = rememberFloaterElbowBadgeLayout(
        chrome = chrome,
        horizontalPadding = elbowBadgeHorizontalPadding,
    )
    var measuredElbowBadgeWidthDp by remember(
        panelId,
        chrome.elbowBadge.visible,
        chrome.elbowBadge.label,
        elbowBadgeHorizontalPadding,
        elbowBadgeLayout.effectiveFontScale,
        elbowBadgeLayout.maxBadgeWidth,
    ) { mutableStateOf<Dp?>(null) }
    val useTrafficLightControls = chrome.actionButtonStyle == FloaterActionButtonStyle.TRAFFIC_LIGHT
    val displayTitle = resolveFloaterDisplayTitle(title = title, chrome = chrome)
    val headerHeightDp = maxOf(chrome.titleBarHeight, minTouchTarget)
    val shadedOuterHeightDp = resolveShadedFloaterOuterHeightDp(look = look, layout = layout)
    val shadedHeaderHeightDp = shadedOuterHeightDp.value.roundToInt().coerceAtLeast(1)
    val currentShadedHeaderHeightDp by rememberUpdatedState(shadedHeaderHeightDp)
    val clampedRect = LayoutPackStateController.enforceFloaterRect(
        rect = rect,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = shadedHeaderHeightDp,
    )
    val hasExtraAction = titleBarExtraAction != null
    var measuredExtraActionWidthDp by remember(panelId, hasExtraAction) { mutableStateOf<Dp?>(null) }
    val extraActionReservedWidth =
        (if (hasExtraAction) measuredExtraActionWidthDp ?: FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp else 0.dp) +
            if (onPopOutToWindow != null) minTouchTarget else 0.dp
    val useCompactOverflow = shouldCollapseFloaterCaptionActions(
        floaterWidthDp = (clampedRect.widthDp.dp - sharpBevelFrameInset * 2).coerceAtLeast(0.dp),
        chrome = chrome,
        minTouchTarget = minTouchTarget,
        elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
        useTrafficLightControls = useTrafficLightControls,
        canMinimise = canMinimise,
        canClose = canClose,
        layoutDirection = layoutDirection,
        extraActionWidth = extraActionReservedWidth,
        measuredElbowBadgeWidth = if (chrome.elbowBadge.visible) {
            measuredElbowBadgeWidthDp ?: elbowBadgeLayout.estimatedTotalWidth
        } else {
            null
        },
    )
    val wrapExtraActionToSecondRow = hasExtraAction && shouldWrapFloaterExtraActionToSecondRow(
        floaterWidthDp = (clampedRect.widthDp.dp - sharpBevelFrameInset * 2).coerceAtLeast(0.dp),
        chrome = chrome,
        minTouchTarget = minTouchTarget,
        useTrafficLightControls = useTrafficLightControls,
        canClose = canClose,
        extraActionWidth = extraActionReservedWidth,
        measuredElbowBadgeWidth = if (chrome.elbowBadge.visible) {
            measuredElbowBadgeWidthDp ?: elbowBadgeLayout.estimatedTotalWidth
        } else {
            null
        },
        layoutDirection = layoutDirection,
    )
    val containerSizeModifier = if (shaded) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    val initialClampedRect = remember(panelId) { clampedRect }
    val onResetGeometry: () -> Unit = {
        val resetHandler = currentOnResetRect
        if (resetHandler != null) {
            resetHandler()
        } else {
            currentOnRectChange(
                LayoutPackStateController.enforceFloaterRect(
                    rect = initialClampedRect,
                    viewport = currentViewport,
                    shaded = currentShaded,
                    headerHeightDp = currentShadedHeaderHeightDp,
                ),
            )
        }
    }
    LaunchedEffect(useCompactOverflow) {
        if (!useCompactOverflow && overflowMenuOpen) {
            overflowMenuOpen = false
        }
    }

    LaunchedEffect(geometryPopoverOpen, shouldRestoreGeometryTriggerFocus, useCompactOverflow) {
        if (!geometryPopoverOpen && shouldRestoreGeometryTriggerFocus) {
            shouldRestoreGeometryTriggerFocus = false
            if (useCompactOverflow) {
                val _ = overflowTriggerFocusRequester.requestFocusSafely()
            } else {
                val _ = geometryTriggerFocusRequester.requestFocusSafely()
            }
        }
    }

    LaunchedEffect(overflowMenuOpen, shouldRestoreOverflowTriggerFocus, useCompactOverflow) {
        if (!overflowMenuOpen && shouldRestoreOverflowTriggerFocus) {
            shouldRestoreOverflowTriggerFocus = false
            if (useCompactOverflow) {
                val _ = overflowTriggerFocusRequester.requestFocusSafely()
            }
        }
    }

    val titlebarCd = stringResource(R.string.desktop_floater_titlebar_cd, title)
    val geometryCd = stringResource(R.string.desktop_floater_geometry_cd, title)
    val moreActionsCd = stringResource(R.string.inventory_preview_more_actions)
    val expandedStateLabel = stringResource(R.string.a11y_state_expanded)
    val collapsedStateLabel = stringResource(R.string.a11y_state_collapsed)
    val geometryStateDescription = if (geometryPopoverOpen) expandedStateLabel else collapsedStateLabel
    val overflowStateDescription = if (overflowMenuOpen) expandedStateLabel else collapsedStateLabel
    val shadeCd = stringResource(
        if (shaded) R.string.desktop_floater_unshade_cd else R.string.desktop_floater_shade_cd,
        title,
    )
    val shadeStateDescription = if (shaded) collapsedStateLabel else expandedStateLabel
    val minimiseCd = stringResource(R.string.desktop_floater_minimise_cd, title)
    val closeCd = stringResource(R.string.desktop_floater_close_cd, title)
    val resizeCd = stringResource(R.string.desktop_floater_resize_cd, title)
    val moveLeftLabel = stringResource(R.string.desktop_floater_move_left_cd)
    val moveRightLabel = stringResource(R.string.desktop_floater_move_right_cd)
    val moveUpLabel = stringResource(R.string.desktop_floater_move_up_cd)
    val moveDownLabel = stringResource(R.string.desktop_floater_move_down_cd)
    val widerLabel = stringResource(R.string.desktop_floater_resize_wider_cd)
    val narrowerLabel = stringResource(R.string.desktop_floater_resize_narrower_cd)
    val tallerLabel = stringResource(R.string.desktop_floater_resize_taller_cd)
    val shorterLabel = stringResource(R.string.desktop_floater_resize_shorter_cd)

    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val moveCustomActions = buildFloaterMoveCustomActions(
        moveLeftLabel = moveLeftLabel,
        moveRightLabel = moveRightLabel,
        moveUpLabel = moveUpLabel,
        moveDownLabel = moveDownLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        currentShaded = { currentShaded },
        currentHeaderHeightDp = { currentShadedHeaderHeightDp },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
        performUiAudio = { currentPerformUiAudio(it) },
    )
    val resizeCustomActions = buildFloaterResizeCustomActions(
        widerLabel = widerLabel,
        narrowerLabel = narrowerLabel,
        tallerLabel = tallerLabel,
        shorterLabel = shorterLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        currentShaded = { currentShaded },
        currentHeaderHeightDp = { currentShadedHeaderHeightDp },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
        performUiAudio = { currentPerformUiAudio(it) },
    )

    val offsetXPx = with(density) { clampedRect.xDp.dp.roundToPx() }
    val offsetYPx = with(density) { clampedRect.yDp.dp.roundToPx() }
    val resizeOutset = if (shaded) 0.dp else FLOATER_RESIZE_OUTER_OUTSET
    val resizeOutsetPx = with(density) { resizeOutset.roundToPx() }
    val focusInteractionSource = remember(panelId) { MutableInteractionSource() }
    var focusedByPointer by remember(panelId) { mutableStateOf(false) }
    val currentFocusRequester by rememberUpdatedState(focusRequester)
    val focusFromPointer: () -> Unit = {
        currentOnFocus()
        if (!hasComposeFocus) {
            focusedByPointer = true
            val _ = runCatching { currentFocusRequester.requestFocus() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }
    var activeResizeEdge by remember(panelId) { mutableStateOf<FloaterResizeEdge?>(null) }
    val isGeometricSteppedChrome = chrome.isGeometricStepped &&
        !isSharpBevel &&
        !chrome.isStargateTacticalFrame &&
        !chrome.isCyberpunkCornerTicksFrame &&
        !chrome.isPipBoyBracketsFrame

    // Anchor to the physical top-left regardless of layout direction: a plain parent Box
    // aligns TopStart, which mirrors to the top-right in RTL, and the physical absoluteOffset
    // below would then push the floater past the right viewport edge. The anchor owns zIndex
    // so sibling floaters still stack by stackIndex; pointer handling stays on the inner Box.
    Box(
        modifier = Modifier
            .zIndex(stackIndex.toFloat())
            .fillMaxWidth()
            .wrapContentHeight(align = Alignment.Top, unbounded = true),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        Box(
            modifier = modifier
                .absoluteOffset { IntOffset(offsetXPx - resizeOutsetPx, offsetYPx - resizeOutsetPx) }
                .width(clampedRect.widthDp.dp + resizeOutset * 2)
                .then(
                    if (shaded) {
                        Modifier.heightIn(min = shadedOuterHeightDp)
                    } else {
                        Modifier.height(clampedRect.heightDp.dp + resizeOutset * 2)
                    },
                )
                .pointerInput(panelId) {
                    awaitEachGesture {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            val isPrimaryOrTouch = event.changes.any { change ->
                                change.pressed && isPrimaryOrTouchPointerPress(change, event.buttons)
                            }
                            if (isPrimaryOrTouch) {
                                focusFromPointer()
                            }
                        }
                        // Consume any unconsumed events in Main pass (after children) so drags/scrolls never leak to the 3D world.
                        while (true) {
                            val mainEvent = awaitPointerEvent(PointerEventPass.Main)
                            mainEvent.changes.forEach { change ->
                                if (!change.isConsumed) change.consume()
                            }
                            if (mainEvent.changes.none { it.pressed }) break
                        }
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(clampedRect.widthDp.dp)
                    .then(
                        if (shaded) {
                            Modifier.heightIn(min = shadedOuterHeightDp)
                        } else {
                            Modifier.height(clampedRect.heightDp.dp)
                        },
                    )
                    .accessibleOverlayPane(title)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        val focused = focusState.hasFocus
                        if (!focusState.isFocused) {
                            focusedByPointer = false
                        }
                        if (hasComposeFocus != focused) {
                            hasComposeFocus = focused
                            val effectiveFocus = focused || overflowMenuOpen || geometryPopoverOpen
                            if (lastReportedFocus != effectiveFocus) {
                                lastReportedFocus = effectiveFocus
                                currentOnComposeFocusChanged?.invoke(effectiveFocus)
                            }
                        }
                        if (focused) currentOnFocus()
                    }
                    .then(
                        if (focusedByPointer) {
                            Modifier
                        } else {
                            Modifier.linkpointFocusRing(
                                interactionSource = focusInteractionSource,
                                shape = chrome.shape,
                            )
                        },
                    )
                    .focusable(interactionSource = focusInteractionSource)
                    .onKeyEvent { event ->
                        handleFloaterKeyEvent(
                            event = event,
                            rect = currentRect,
                            viewport = currentViewport,
                            canClose = canClose,
                            canMinimise = canMinimise,
                            isCaptured = false,
                            shaded = currentShaded,
                            headerHeightDp = currentShadedHeaderHeightDp,
                            onRectChange = currentOnRectChange,
                            onClose = {
                                currentPerformUiAudio(UiInteractionSound.DRAWER_CLOSE)
                                currentOnClose()
                            },
                            onMinimise = {
                                currentPerformUiAudio(UiInteractionSound.DRAWER_CLOSE)
                                currentOnMinimise()
                            },
                        )
                    }
                    .testTag("desktop_floater_$panelId"),
            ) {
                FloaterWindowSurface(
                    panelId = panelId,
                    title = title,
                    chrome = chrome,
                    look = look,
                    layout = layout,
                    cs = cs,
                    density = density,
                    layoutDirection = layoutDirection,
                    isFocused = isFocused,
                    shaded = shaded,
                    canMinimise = canMinimise,
                    canClose = canClose,
                    isSharpBevel = isSharpBevel,
                    sharpBevelFrameInset = sharpBevelFrameInset,
                    isGeometricSteppedChrome = isGeometricSteppedChrome,
                    minTouchTarget = minTouchTarget,
                    headerHeightDp = headerHeightDp,
                    shadedHeaderHeightDp = shadedHeaderHeightDp,
                    clampedRect = clampedRect,
                    modifier = containerSizeModifier,
                    elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
                    elbowBadgeLayout = elbowBadgeLayout,
                    measuredElbowBadgeWidthDp = measuredElbowBadgeWidthDp,
                    onMeasuredElbowBadgeWidthChange = { measuredElbowBadgeWidthDp = it },
                    useTrafficLightControls = useTrafficLightControls,
                    displayTitle = displayTitle,
                    useCompactOverflow = useCompactOverflow,
                    wrapExtraActionToSecondRow = wrapExtraActionToSecondRow,
                    measuredExtraActionWidthDp = measuredExtraActionWidthDp,
                    onMeasuredExtraActionWidthChange = { measuredExtraActionWidthDp = it },
                    titlebarCd = titlebarCd,
                    geometryCd = geometryCd,
                    moreActionsCd = moreActionsCd,
                    geometryStateDescription = geometryStateDescription,
                    overflowStateDescription = overflowStateDescription,
                    shadeCd = shadeCd,
                    shadeStateDescription = shadeStateDescription,
                    minimiseCd = minimiseCd,
                    closeCd = closeCd,
                    moveCustomActions = moveCustomActions,
                    overflowMenuOpen = overflowMenuOpen,
                    onOverflowMenuOpenChange = { overflowMenuOpen = it },
                    onRestoreOverflowFocusChange = { shouldRestoreOverflowTriggerFocus = it },
                    overflowTriggerFocusRequester = overflowTriggerFocusRequester,
                    geometryPopoverOpen = geometryPopoverOpen,
                    onGeometryPopoverOpenChange = { geometryPopoverOpen = it },
                    onRestoreGeometryFocus = { shouldRestoreGeometryTriggerFocus = true },
                    geometryTriggerFocusRequester = geometryTriggerFocusRequester,
                    activeResizeEdge = activeResizeEdge,
                    currentRect = { currentRect },
                    currentViewport = { currentViewport },
                    currentShaded = { currentShaded },
                    currentShadedHeaderHeightDp = { currentShadedHeaderHeightDp },
                    currentOnFocus = { currentOnFocus() },
                    currentOnRectChange = { updated -> currentOnRectChange(updated) },
                    currentOnTransientRectChange = { currentOnTransientRectChange },
                    currentOnRectCommit = { currentOnRectCommit?.invoke() },
                    currentOnToggleShade = { currentOnToggleShade() },
                    currentOnMinimise = { currentOnMinimise() },
                    currentOnClose = { currentOnClose() },
                    currentPerformUiAudio = { currentPerformUiAudio(it) },
                    onFocus = onFocus,
                    onResetGeometry = onResetGeometry,
                    onToggleShade = onToggleShade,
                    onMinimise = onMinimise,
                    onClose = onClose,
                    titleBarExtraAction = titleBarExtraAction,
                    onPopOutToWindow = onPopOutToWindow,
                    content = content,
                )
            }
            if (!shaded) {
                FloaterPerimeterResizeLayer(
                    panelId = panelId,
                    chrome = chrome,
                    canClose = canClose,
                    canMinimise = canMinimise,
                    resizeCd = resizeCd,
                    resizeCustomActions = resizeCustomActions,
                    activeResizeEdge = activeResizeEdge,
                    onActiveResizeEdgeChange = { edge -> activeResizeEdge = edge },
                    currentRect = { currentRect },
                    currentViewport = { currentViewport },
                    currentShaded = { currentShaded },
                    currentHeaderHeightDp = { currentShadedHeaderHeightDp },
                    onFocus = focusFromPointer,
                    onRectChange = { updated -> currentOnRectChange(updated) },
                    onTransientRectChange = { updated -> (currentOnTransientRectChange ?: currentOnRectChange).invoke(updated) },
                    onRectCommit = { currentOnRectCommit?.invoke() },
                    onClose = { currentOnClose() },
                    onMinimise = { currentOnMinimise() },
                    showPrimaryGripIcon = !isGeometricSteppedChrome,
                )
            }
        }
    }
}

@Composable
private fun FloaterWindowSurface(
    panelId: String,
    title: String,
    chrome: app.linkpoint.viewer.theme.ResolvedFloaterChrome,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    layout: app.linkpoint.viewer.theme.LayoutPack,
    cs: androidx.compose.material3.ColorScheme,
    density: androidx.compose.ui.unit.Density,
    layoutDirection: LayoutDirection,
    isFocused: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    isSharpBevel: Boolean,
    sharpBevelFrameInset: Dp,
    isGeometricSteppedChrome: Boolean,
    minTouchTarget: Dp,
    headerHeightDp: Dp,
    shadedHeaderHeightDp: Int,
    clampedRect: LpRect,
    modifier: Modifier,
    elbowBadgeHorizontalPadding: Dp,
    elbowBadgeLayout: FloaterElbowBadgeLayout,
    measuredElbowBadgeWidthDp: Dp?,
    onMeasuredElbowBadgeWidthChange: (Dp) -> Unit,
    useTrafficLightControls: Boolean,
    displayTitle: String,
    useCompactOverflow: Boolean,
    wrapExtraActionToSecondRow: Boolean,
    measuredExtraActionWidthDp: Dp?,
    onMeasuredExtraActionWidthChange: (Dp) -> Unit,
    titlebarCd: String,
    geometryCd: String,
    moreActionsCd: String,
    geometryStateDescription: String,
    overflowStateDescription: String,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    moveCustomActions: List<androidx.compose.ui.semantics.CustomAccessibilityAction>,
    overflowMenuOpen: Boolean,
    onOverflowMenuOpenChange: (Boolean) -> Unit,
    onRestoreOverflowFocusChange: (Boolean) -> Unit,
    overflowTriggerFocusRequester: FocusRequester,
    geometryPopoverOpen: Boolean,
    onGeometryPopoverOpenChange: (Boolean) -> Unit,
    onRestoreGeometryFocus: () -> Unit,
    geometryTriggerFocusRequester: FocusRequester,
    activeResizeEdge: FloaterResizeEdge?,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentShadedHeaderHeightDp: () -> Int,
    currentOnFocus: () -> Unit,
    currentOnRectChange: (LpRect) -> Unit,
    currentOnTransientRectChange: () -> ((LpRect) -> Unit)?,
    currentOnRectCommit: () -> Unit,
    currentOnToggleShade: () -> Unit,
    currentOnMinimise: () -> Unit,
    currentOnClose: () -> Unit,
    currentPerformUiAudio: (UiInteractionSound) -> Unit,
    onFocus: () -> Unit,
    onResetGeometry: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    titleBarExtraAction: (@Composable () -> Unit)?,
    onPopOutToWindow: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val glassEnabled = LocalGlassEffectsEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    var isMoving by remember(panelId) { mutableStateOf(false) }
    val isResizing = activeResizeEdge != null
    val isDraggingWindow = isMoving || isResizing
    val titlebarInteractionSource = remember(panelId) { MutableInteractionSource() }
    val isTitlebarHovered by titlebarInteractionSource.collectIsHoveredAsState()
    // Resting shadow is rendered by desktopShadow; only add Surface shadowElevation lift while dragging.
    val effectiveElevation = resolveFloaterEffectiveElevation(
        baseElevation = 0.dp,
        isDragging = isDraggingWindow,
        dragElevationDelta = stateTokens.dragElevationDelta,
        shadowPolicy = look.overlayShadowPolicy,
    )
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL &&
        !isSharpBevel &&
        !chrome.isWinampClassicChrome
    val isMacAqua = layout.navChrome == NavChrome.MAC_AQUA
    val isGlossChrome = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
    val isFrostedChrome = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val titleBarBackground = if (chrome.isGlassChrome && !glassEnabled) {
        chrome.titleBarBackground.copy(alpha = 1f)
    } else {
        chrome.titleBarBackground
    }
    val win95TitlebarGradient = if (isWin95SharpBevelChrome(look = look, layout = layout)) {
        resolveWin95TitlebarGradientColors(
            colorScheme = cs,
            highContrast = look.highContrast,
            startColor = titleBarBackground,
            preferredContent = chrome.titleBarForeground,
        )
    } else {
        null
    }
    val titleBarForeground = win95TitlebarGradient?.content ?: chrome.titleBarForeground
    val isMacAquaChrome = chrome.isMacAquaChrome
    val porcelainOwnsFill = isMacAquaChrome && chrome.windowSurface != Color.Transparent
    val stargateAccentColor = if (isFocused) cs.primary else cs.outlineVariant
    val artDecoAccentColor = (chrome.border?.brush as? SolidColor)?.value
        ?: if (isFocused) cs.primary else cs.outlineVariant
    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = chrome.shape,
        containerColor = if (porcelainOwnsFill) Color.Transparent else chrome.windowSurface,
        contentColor = cs.onSurface,
        border = resolveFloaterSurfaceBorder(
            chrome = chrome,
            isGlossChrome = isGlossChrome,
            isFrostedChrome = isFrostedChrome,
            isGeometricSteppedChrome = isGeometricSteppedChrome,
        ),
        borderColor = null,
        useDefaultBorder = false,
        tonalElevation = if (porcelainOwnsFill) 0.dp else Dp.Unspecified,
        shadowElevation = if (porcelainOwnsFill) 0.dp else effectiveElevation,
        applySurfaceTreatment = !isMacAquaChrome && !chrome.isWinampClassicChrome,
        backdropColor = if (porcelainOwnsFill) chrome.windowSurface else null,
        contentPadding = PaddingValues(sharpBevelFrameInset),
        modifier = modifier
            .desktopShadow(spec = chrome.shadow, shape = chrome.shape)
            .then(
                if (porcelainOwnsFill && effectiveElevation > 0.dp) {
                    Modifier.shadow(elevation = effectiveElevation, shape = chrome.shape, clip = false)
                } else {
                    Modifier
                },
            )
            .themedInteractiveStateOverlay(
                tokens = stateTokens,
                shape = chrome.shape,
                enabled = true,
                dragged = isDraggingWindow,
                borderWidth = look.emphasisBorderWidth((chrome.borderWidth + 1.dp).coerceAtLeast(2.dp)),
                drawBorder = shouldDrawFloaterInteractiveDragBorder(
                    isSharpBevel = isSharpBevel,
                    isRoundedBevel = isRoundedBevel,
                ),
            )
            .then(
                floaterCornerFrameModifier(
                    panelId = panelId,
                    chrome = chrome,
                    layout = layout,
                    look = look,
                    colorScheme = cs,
                    isFocused = isFocused,
                    shaded = shaded,
                    titleBarBackground = titleBarBackground,
                    isMacAquaChrome = isMacAquaChrome,
                    porcelainOwnsFill = porcelainOwnsFill,
                    isGeometricSteppedChrome = isGeometricSteppedChrome,
                    stargateAccentColor = stargateAccentColor,
                    artDecoAccentColor = artDecoAccentColor,
                    headerHeightDp = headerHeightDp,
                    showStargateChevronNotches = !shaded && clampedRect.widthDp >= 240,
                    highContrast = LocalHighContrastEnabled.current || look.highContrast,
                ),
            ),
    ) {
        val compactActiveAccentColor = if (chrome.isCompactDockChrome && chrome.isActive) {
            (chrome.border?.brush as? SolidColor)?.value
        } else {
            null
        }
        val frameInsetOverlayModifier = when {
            compactActiveAccentColor != null -> Modifier.drawWithContent {
                drawContent()
                val borderInset = chrome.borderWidth.toPx()
                val barWidthPx = 2.dp.toPx()
                val startX = if (layoutDirection == LayoutDirection.Rtl) {
                    (size.width - borderInset - barWidthPx).coerceAtLeast(0f)
                } else {
                    borderInset
                }
                drawRect(
                    color = compactActiveAccentColor,
                    topLeft = Offset(startX, borderInset),
                    size = Size(barWidthPx, (size.height - borderInset * 2f).coerceAtLeast(0f)),
                )
            }

            chrome.isWinampClassicChrome && !look.highContrast -> Modifier.drawWithContent {
                drawContent()
                val stroke = 1.dp.toPx()
                val borderInset = chrome.borderWidth.toPx()
                val startX = borderInset
                val endX = (size.width - borderInset).coerceAtLeast(startX)
                drawLine(
                    color = ColorContrast.WHITE.copy(alpha = if (chrome.isActive) 0.22f else 0.16f),
                    start = Offset(startX, borderInset + stroke / 2f),
                    end = Offset(endX, borderInset + stroke / 2f),
                    strokeWidth = stroke,
                )
                drawLine(
                    color = ColorContrast.BLACK.copy(alpha = if (chrome.isActive) 0.70f else 0.60f),
                    start = Offset(startX, size.height - borderInset - stroke / 2f),
                    end = Offset(endX, size.height - borderInset - stroke / 2f),
                    strokeWidth = stroke,
                )
            }

            else -> Modifier
        }
        Column(modifier = modifier.then(frameInsetOverlayModifier)) {
            FloaterTitleBar(
                panelId = panelId,
                title = title,
                chrome = chrome,
                look = look,
                density = density,
                stateTokens = stateTokens,
                titlebarInteractionSource = titlebarInteractionSource,
                isTitlebarHovered = isTitlebarHovered,
                isMoving = isMoving,
                onMovingChange = { isMoving = it },
                isFocused = isFocused,
                shaded = shaded,
                canMinimise = canMinimise,
                canClose = canClose,
                isSharpBevel = isSharpBevel,
                isRoundedBevel = isRoundedBevel,
                isFrostedChrome = isFrostedChrome,
                isMacAquaChrome = isMacAquaChrome,
                isMacAqua = isMacAqua,
                titleBarBackground = titleBarBackground,
                win95TitlebarGradient = win95TitlebarGradient,
                titleBarForeground = titleBarForeground,
                minTouchTarget = minTouchTarget,
                headerHeightDp = headerHeightDp,
                shadedHeaderHeightDp = shadedHeaderHeightDp,
                elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
                elbowBadgeLayout = elbowBadgeLayout,
                measuredElbowBadgeWidthDp = measuredElbowBadgeWidthDp,
                onMeasuredElbowBadgeWidthChange = onMeasuredElbowBadgeWidthChange,
                useTrafficLightControls = useTrafficLightControls,
                displayTitle = displayTitle,
                useCompactOverflow = useCompactOverflow,
                wrapExtraActionToSecondRow = wrapExtraActionToSecondRow,
                measuredExtraActionWidthDp = measuredExtraActionWidthDp,
                onMeasuredExtraActionWidthChange = onMeasuredExtraActionWidthChange,
                titlebarCd = titlebarCd,
                geometryCd = geometryCd,
                moreActionsCd = moreActionsCd,
                geometryStateDescription = geometryStateDescription,
                overflowStateDescription = overflowStateDescription,
                shadeCd = shadeCd,
                shadeStateDescription = shadeStateDescription,
                minimiseCd = minimiseCd,
                closeCd = closeCd,
                moveCustomActions = moveCustomActions,
                overflowMenuOpen = overflowMenuOpen,
                onOverflowMenuOpenChange = onOverflowMenuOpenChange,
                onRestoreOverflowFocusChange = onRestoreOverflowFocusChange,
                overflowTriggerFocusRequester = overflowTriggerFocusRequester,
                geometryPopoverOpen = geometryPopoverOpen,
                onGeometryPopoverOpenChange = onGeometryPopoverOpenChange,
                onRestoreGeometryFocus = onRestoreGeometryFocus,
                geometryTriggerFocusRequester = geometryTriggerFocusRequester,
                currentRect = currentRect,
                currentViewport = currentViewport,
                currentShaded = currentShaded,
                currentShadedHeaderHeightDp = currentShadedHeaderHeightDp,
                currentOnFocus = currentOnFocus,
                currentOnRectChange = currentOnRectChange,
                currentOnTransientRectChange = currentOnTransientRectChange,
                currentOnRectCommit = currentOnRectCommit,
                currentOnToggleShade = currentOnToggleShade,
                currentOnMinimise = currentOnMinimise,
                currentOnClose = currentOnClose,
                currentPerformUiAudio = currentPerformUiAudio,
                onFocus = onFocus,
                onResetGeometry = onResetGeometry,
                onToggleShade = onToggleShade,
                onMinimise = onMinimise,
                onClose = onClose,
                titleBarExtraAction = titleBarExtraAction,
                onPopOutToWindow = onPopOutToWindow,
            )
            if (!shaded) {
                FloaterExpandedBodySection(
                    panelId = panelId,
                    chrome = chrome,
                    look = look,
                    cs = cs,
                    isFocused = isFocused,
                    isGeometricSteppedChrome = isGeometricSteppedChrome,
                    artDecoAccentColor = artDecoAccentColor,
                    elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
                    clampedRectWidthDp = clampedRect.widthDp,
                    sharpBevelFrameInset = sharpBevelFrameInset,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun FloaterTitleBar(
    panelId: String,
    title: String,
    chrome: app.linkpoint.viewer.theme.ResolvedFloaterChrome,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    density: androidx.compose.ui.unit.Density,
    stateTokens: app.linkpoint.viewer.ui.components.ThemedControlStateTokens,
    titlebarInteractionSource: MutableInteractionSource,
    isTitlebarHovered: Boolean,
    isMoving: Boolean,
    onMovingChange: (Boolean) -> Unit,
    isFocused: Boolean,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    isSharpBevel: Boolean,
    isRoundedBevel: Boolean,
    isFrostedChrome: Boolean,
    isMacAquaChrome: Boolean,
    isMacAqua: Boolean,
    titleBarBackground: Color,
    win95TitlebarGradient: app.linkpoint.viewer.ui.components.Win95TitlebarGradientColors?,
    titleBarForeground: Color,
    minTouchTarget: Dp,
    headerHeightDp: Dp,
    shadedHeaderHeightDp: Int,
    elbowBadgeHorizontalPadding: Dp,
    elbowBadgeLayout: FloaterElbowBadgeLayout,
    measuredElbowBadgeWidthDp: Dp?,
    onMeasuredElbowBadgeWidthChange: (Dp) -> Unit,
    useTrafficLightControls: Boolean,
    displayTitle: String,
    useCompactOverflow: Boolean,
    wrapExtraActionToSecondRow: Boolean,
    measuredExtraActionWidthDp: Dp?,
    onMeasuredExtraActionWidthChange: (Dp) -> Unit,
    titlebarCd: String,
    geometryCd: String,
    moreActionsCd: String,
    geometryStateDescription: String,
    overflowStateDescription: String,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    moveCustomActions: List<androidx.compose.ui.semantics.CustomAccessibilityAction>,
    overflowMenuOpen: Boolean,
    onOverflowMenuOpenChange: (Boolean) -> Unit,
    onRestoreOverflowFocusChange: (Boolean) -> Unit,
    overflowTriggerFocusRequester: FocusRequester,
    geometryPopoverOpen: Boolean,
    onGeometryPopoverOpenChange: (Boolean) -> Unit,
    onRestoreGeometryFocus: () -> Unit,
    geometryTriggerFocusRequester: FocusRequester,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentShadedHeaderHeightDp: () -> Int,
    currentOnFocus: () -> Unit,
    currentOnRectChange: (LpRect) -> Unit,
    currentOnTransientRectChange: () -> ((LpRect) -> Unit)?,
    currentOnRectCommit: () -> Unit,
    currentOnToggleShade: () -> Unit,
    currentOnMinimise: () -> Unit,
    currentOnClose: () -> Unit,
    currentPerformUiAudio: (UiInteractionSound) -> Unit,
    onFocus: () -> Unit,
    onResetGeometry: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
    titleBarExtraAction: (@Composable () -> Unit)?,
    onPopOutToWindow: (() -> Unit)?,
) {
    var lastTitlebarTapUptimeMs by remember(panelId) { mutableLongStateOf(0L) }
    val titlebarFocusShape = chrome.titleBarFocusShape
    val headerDecorationModifier = Modifier.floaterHeaderDecoration(
        chrome = chrome,
        look = look,
        isSharpBevel = isSharpBevel,
        isRoundedBevel = isRoundedBevel,
        isFrostedChrome = isFrostedChrome,
        isMacAquaChrome = isMacAquaChrome,
        isMacAqua = isMacAqua,
        titleBarBackground = titleBarBackground,
        shaded = shaded,
    )
    val titleTextStyle = resolveFloaterTitleTextStyle(
        chrome = chrome,
        look = look,
        baseStyle = MaterialTheme.typography.titleSmall,
    )
    val renderedTitle = if (chrome.headerStyle == DesktopHeaderStyle.TERMINAL_BAR) {
        "> $displayTitle"
    } else {
        displayTitle
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = headerHeightDp)
            .height(IntrinsicSize.Min)
            .then(
                when {
                    isMacAquaChrome || isMacAqua || isFrostedChrome -> Modifier

                    win95TitlebarGradient != null -> Modifier.background(
                        Brush.horizontalGradient(
                            listOf(win95TitlebarGradient.start, win95TitlebarGradient.end),
                        ),
                    )

                    else -> Modifier.background(titleBarBackground)
                },
            )
            .then(headerDecorationModifier)
            .hoverable(interactionSource = titlebarInteractionSource, enabled = true)
            .themedPointerHoverIcon(enabled = true, icon = PointerIcon.Hand)
            .themedInteractiveStateOverlay(
                tokens = stateTokens,
                shape = titlebarFocusShape,
                enabled = true,
                hovered = isTitlebarHovered,
                dragged = isMoving,
                drawBorder = false,
            )
            .linkpointDpadCapture(
                shape = titlebarFocusShape,
                onCapturedKeyEvent = { event ->
                    handleFloaterKeyEvent(
                        event = event,
                        rect = currentRect(),
                        viewport = currentViewport(),
                        canClose = canClose,
                        canMinimise = canMinimise,
                        isCaptured = true,
                        shaded = currentShaded(),
                        headerHeightDp = currentShadedHeaderHeightDp(),
                        onRectChange = currentOnRectChange,
                        onClose = currentOnClose,
                        onMinimise = currentOnMinimise,
                    )
                },
            )
            .semantics {
                contentDescription = titlebarCd
                customActions = moveCustomActions
            }
            .testTag("floater_titlebar_$panelId")
            .padding(chrome.titleBarPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(chrome.titleBarGap),
    ) {
        if (useTrafficLightControls && (!useCompactOverflow || canClose)) {
            FloaterAquaTrafficLightsRow(
                panelId = panelId,
                chrome = chrome,
                isFocused = isFocused,
                shaded = shaded,
                canClose = canClose,
                canMinimise = canMinimise && !useCompactOverflow,
                showShade = !useCompactOverflow,
                closeCd = closeCd,
                minimiseCd = minimiseCd,
                shadeCd = shadeCd,
                shadeStateDescription = shadeStateDescription,
                onClose = onClose,
                onMinimise = onMinimise,
                onFocus = onFocus,
                onToggleShade = onToggleShade,
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(panelId) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!isPrimaryOrTouchPointerPress(down, currentEvent.buttons)) {
                            lastTitlebarTapUptimeMs = 0L
                            return@awaitEachGesture
                        }
                        currentOnFocus()
                        var dragAccumX = 0f
                        var dragAccumY = 0f
                        var runningRect = currentRect()
                        var dragged = false
                        var emittedDragUpdate = false
                        var totalDragPx = 0f
                        val slopPx = viewConfiguration.touchSlop
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (!dragged && !change.isConsumed) {
                                        val nowMs = change.uptimeMillis
                                        val isDoubleTap = lastTitlebarTapUptimeMs > 0L &&
                                            (nowMs - lastTitlebarTapUptimeMs) in 1L..viewConfiguration.doubleTapTimeoutMillis
                                        if (isDoubleTap) {
                                            lastTitlebarTapUptimeMs = 0L
                                            currentPerformUiAudio(UiInteractionSound.SELECTION_TICK)
                                            currentOnToggleShade()
                                        } else {
                                            lastTitlebarTapUptimeMs = nowMs
                                        }
                                    }
                                    change.consume()
                                    break
                                }
                                val delta = change.position - change.previousPosition
                                if (!dragged) {
                                    totalDragPx += delta.getDistance()
                                    if (totalDragPx >= slopPx) {
                                        dragged = true
                                        onMovingChange(true)
                                        runningRect = currentRect()
                                    }
                                }
                                if (dragged && (delta.x != 0f || delta.y != 0f)) {
                                    change.consume()
                                    dragAccumX += with(density) { delta.x.toDp().value }
                                    dragAccumY += with(density) { delta.y.toDp().value }
                                    val dx = dragAccumX.roundToInt()
                                    val dy = dragAccumY.roundToInt()
                                    if (dx != 0 || dy != 0) {
                                        dragAccumX -= dx
                                        dragAccumY -= dy
                                        val clamped = translateFloaterRect(
                                            rect = runningRect,
                                            dxDp = dx,
                                            dyDp = dy,
                                            viewport = currentViewport(),
                                            shaded = currentShaded(),
                                            headerHeightDp = currentShadedHeaderHeightDp(),
                                        )
                                        runningRect = clamped
                                        (currentOnTransientRectChange() ?: currentOnRectChange).invoke(clamped)
                                        emittedDragUpdate = true
                                    }
                                }
                            }
                        } finally {
                            onMovingChange(false)
                            if (emittedDragUpdate) {
                                currentOnRectCommit()
                            }
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(chrome.titleBarGap),
        ) {
            if (chrome.elbowBadge.visible) {
                FloaterTitleBarElbowBadge(
                    panelId = panelId,
                    chrome = chrome,
                    elbowBadgeLayout = elbowBadgeLayout,
                    elbowBadgeHorizontalPadding = elbowBadgeHorizontalPadding,
                    onMeasuredWidthChange = { measured ->
                        if (measuredElbowBadgeWidthDp != measured) {
                            onMeasuredElbowBadgeWidthChange(measured)
                        }
                    },
                )
            }
            if (isMacAqua && !useTrafficLightControls) {
                MacAquaTrafficLights()
            }
            FloaterTitleBarDecoratedTitle(
                panelId = panelId,
                chrome = chrome,
                look = look,
                isFocused = isFocused,
                renderedTitle = renderedTitle,
                displayTitle = displayTitle,
                titleTextStyle = titleTextStyle,
                titleBarForeground = titleBarForeground,
                modifier = Modifier.weight(1f),
            )
        }
        if (titleBarExtraAction != null && !wrapExtraActionToSecondRow) {
            Box(
                modifier = Modifier.onSizeChanged { size ->
                    if (size.width > 0) {
                        val measured = with(density) { size.width.toDp() }
                        if (measuredExtraActionWidthDp != measured) {
                            onMeasuredExtraActionWidthChange(measured)
                        }
                    }
                },
            ) {
                titleBarExtraAction()
            }
        }
        FloaterTitleBarCaptionActions(
            panelId = panelId,
            title = title,
            chrome = chrome,
            useCompactOverflow = useCompactOverflow,
            useTrafficLightControls = useTrafficLightControls,
            shaded = shaded,
            canMinimise = canMinimise,
            canClose = canClose,
            minTouchTarget = minTouchTarget,
            moreActionsCd = moreActionsCd,
            geometryCd = geometryCd,
            geometryStateDescription = geometryStateDescription,
            overflowStateDescription = overflowStateDescription,
            shadeCd = shadeCd,
            shadeStateDescription = shadeStateDescription,
            minimiseCd = minimiseCd,
            closeCd = closeCd,
            overflowMenuOpen = overflowMenuOpen,
            onOverflowMenuOpenChange = onOverflowMenuOpenChange,
            onRestoreOverflowFocusChange = onRestoreOverflowFocusChange,
            overflowTriggerFocusRequester = overflowTriggerFocusRequester,
            geometryPopoverOpen = geometryPopoverOpen,
            onGeometryPopoverOpenChange = onGeometryPopoverOpenChange,
            onRestoreGeometryFocus = onRestoreGeometryFocus,
            geometryTriggerFocusRequester = geometryTriggerFocusRequester,
            currentRect = currentRect(),
            currentViewport = currentViewport(),
            shadedHeaderHeightDp = shadedHeaderHeightDp,
            onFocus = onFocus,
            onCurrentFocus = currentOnFocus,
            onRectChange = currentOnRectChange,
            onResetGeometry = onResetGeometry,
            onToggleShade = onToggleShade,
            onMinimise = onMinimise,
            onClose = onClose,
            onPopOutToWindow = onPopOutToWindow,
            standardCaptionButtons = {
                FloaterStandardCaptionButtons(
                    panelId = panelId,
                    chrome = chrome,
                    shaded = shaded,
                    canMinimise = canMinimise,
                    canClose = canClose,
                    shadeCd = shadeCd,
                    shadeStateDescription = shadeStateDescription,
                    minimiseCd = minimiseCd,
                    closeCd = closeCd,
                    onFocus = onFocus,
                    onToggleShade = onToggleShade,
                    onMinimise = onMinimise,
                    onClose = onClose,
                )
            },
        )
    }
    if (titleBarExtraAction != null && wrapExtraActionToSecondRow) {
        FloaterWrappedExtraActionRow(
            panelId = panelId,
            titleBarBackground = titleBarBackground,
            titleBarBackgroundBrush = win95TitlebarGradient?.let {
                Brush.horizontalGradient(listOf(it.start, it.end))
            },
            titleBarPadding = chrome.titleBarPadding,
            onMeasuredWidthChange = { measured ->
                if (measuredExtraActionWidthDp != measured) {
                    onMeasuredExtraActionWidthChange(measured)
                }
            },
            titleBarExtraAction = titleBarExtraAction,
        )
    }
}

@Composable
private fun FloaterTitleBarDecoratedTitle(
    panelId: String,
    chrome: app.linkpoint.viewer.theme.ResolvedFloaterChrome,
    look: app.linkpoint.viewer.theme.ResolvedLook,
    isFocused: Boolean,
    renderedTitle: String,
    displayTitle: String,
    titleTextStyle: androidx.compose.ui.text.TextStyle,
    titleBarForeground: Color,
    modifier: Modifier = Modifier,
) {
    if (chrome.headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL) {
        val badgeColor = if (chrome.stargateChevronLockColor != Color.Unspecified) {
            chrome.stargateChevronLockColor
        } else {
            chrome.headerAccentRuleColor
        }
        StargateFloaterChevronBadge(
            panelId = panelId,
            chevronColor = badgeColor,
            isFocused = isFocused,
            highContrast = look.highContrast,
        )
    }
    if (chrome.headerStyle == DesktopHeaderStyle.GEOMETRIC_STEPPED && chrome.isGeometricStepped) {
        Text(
            text = "◆",
            style = MaterialTheme.typography.labelSmall,
            color = chrome.headerAccentRuleColor,
            modifier = Modifier.clearAndSetSemantics {
                testTag = "floater_art_deco_diamond_$panelId"
            },
        )
    }
    if (chrome.isOrbitalHudChrome && chrome.orbitalBeaconColor != Color.Unspecified) {
        Box(
            modifier = Modifier
                .size(ORBITAL_BEACON_DIAMETER)
                .clip(look.badgeShape)
                .background(chrome.orbitalBeaconColor)
                .clearAndSetSemantics {
                    testTag = "floater_orbital_beacon_$panelId"
                },
        )
    }
    Text(
        text = renderedTitle,
        style = titleTextStyle,
        color = titleBarForeground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .linkpointHeading()
            .then(
                if (renderedTitle != displayTitle) {
                    Modifier.semantics { contentDescription = displayTitle }
                } else {
                    Modifier
                },
            )
            .testTag("floater_title_$panelId"),
    )
}

@Composable
private fun FloaterTitleBarElbowBadge(
    panelId: String,
    chrome: app.linkpoint.viewer.theme.ResolvedFloaterChrome,
    elbowBadgeLayout: FloaterElbowBadgeLayout,
    elbowBadgeHorizontalPadding: Dp,
    onMeasuredWidthChange: (Dp) -> Unit,
) {
    val elbowBadge = chrome.elbowBadge
    val density = LocalDensity.current
    Row(
        modifier = Modifier
            .fillMaxHeight()
            .onSizeChanged { size ->
                if (size.width > 0) {
                    onMeasuredWidthChange(with(density) { size.width.toDp() })
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(
                    min = elbowBadge.elbowWidth,
                    max = elbowBadgeLayout.maxBadgeWidth,
                )
                .clip(elbowBadge.shape)
                .background(elbowBadge.background, elbowBadge.shape)
                .padding(horizontal = elbowBadgeHorizontalPadding)
                .clearAndSetSemantics {
                    testTag = "floater_elbow_badge_$panelId"
                    this[LcarsDecorativeLabelKey] = elbowBadge.label
                },
            contentAlignment = Alignment.Center,
        ) {
            LcarsDecorativeText(
                text = elbowBadge.label,
                style = elbowBadgeLayout.labelStyle,
                color = elbowBadge.foreground,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (elbowBadgeLayout.hasSeparator) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(elbowBadge.separatorWidth)
                    .background(elbowBadge.separatorColor)
                    .testTag("floater_elbow_separator_$panelId"),
            )
        }
    }
}

@Composable
private fun floaterCornerFrameModifier(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    layout: LayoutPack,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isFocused: Boolean,
    shaded: Boolean,
    titleBarBackground: Color,
    isMacAquaChrome: Boolean,
    porcelainOwnsFill: Boolean,
    isGeometricSteppedChrome: Boolean,
    stargateAccentColor: Color,
    artDecoAccentColor: Color,
    headerHeightDp: Dp,
    showStargateChevronNotches: Boolean,
    highContrast: Boolean,
): Modifier = when {
    chrome.isStargateTacticalFrame -> {
        Modifier.stargateTacticalFrameForSurface(
            accentColor = stargateAccentColor,
            containerColor = if (shaded) titleBarBackground else chrome.windowSurface,
            topSurfaceColor = titleBarBackground,
            colorScheme = colorScheme,
            chamferSize = if (shaded) 4.dp else 6.dp,
            showChevronNotches = showStargateChevronNotches,
            highContrast = highContrast,
        )
    }

    isMacAquaChrome -> {
        Modifier.macAquaPorcelainSurface(
            cornerRadius = if (shaded) layout.cornerSmall else layout.cornerMedium,
            containerColor = chrome.windowSurface,
            paintBaseFill = porcelainOwnsFill,
        )
    }

    chrome.isCyberpunkCornerTicksFrame -> {
        val tickColors = resolveCyberpunkFloaterTickColors(
            colorScheme = colorScheme,
            windowSurface = chrome.windowSurface,
            titleBarBackground = titleBarBackground,
            isFocused = isFocused,
            shaded = shaded,
            highContrast = look.highContrast,
        )
        Modifier
            .cyberpunkCornerTicks(
                color = tickColors.bottomColor,
                cutSize = if (shaded) 4.dp else 8.dp,
                topColor = tickColors.topColor,
            )
            .testTag("floater_cyberpunk_frame_$panelId")
    }

    chrome.isPipBoyBracketsFrame -> {
        val bracketColor = resolvePipBoyTacticalAccentColor(
            accentColor = if (isFocused) colorScheme.primary else colorScheme.outlineVariant,
            surfaceBackground = if (shaded) titleBarBackground else chrome.windowSurface,
            highContrast = highContrast,
        )
        Modifier
            .pipBoyCornerBrackets(
                color = bracketColor,
                armLength = if (shaded) 6.dp else 10.dp,
                strokeWidth = if (highContrast) 2.dp else 1.5.dp,
            )
            .testTag("floater_pip_boy_frame_$panelId")
    }

    isGeometricSteppedChrome -> {
        val effectiveTitleBarBackground = titleBarBackground.compositeOver(chrome.windowSurface)
        Modifier
            .artDecoSteppedFrame(
                fallbackAccent = artDecoAccentColor,
                outerStrokeWidth = chrome.borderWidth,
                isFocused = isFocused,
                surfaceBackground = if (shaded) effectiveTitleBarBackground else chrome.windowSurface,
                topSurfaceBackground = if (shaded) null else effectiveTitleBarBackground,
                topZoneHeight = if (shaded) 0.dp else headerHeightDp,
            )
            .testTag("floater_art_deco_frame_$panelId")
    }

    else -> Modifier
}

@Composable
private fun FloaterWrappedExtraActionRow(
    panelId: String,
    titleBarBackground: Color,
    titleBarBackgroundBrush: Brush?,
    titleBarPadding: PaddingValues,
    onMeasuredWidthChange: (Dp) -> Unit,
    titleBarExtraAction: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (titleBarBackgroundBrush != null) {
                    Modifier.background(titleBarBackgroundBrush)
                } else {
                    Modifier.background(titleBarBackground)
                },
            )
            .padding(titleBarPadding)
            .testTag("floater_extra_action_row_$panelId"),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.onSizeChanged { size ->
                if (size.width > 0) {
                    onMeasuredWidthChange(with(density) { size.width.toDp() })
                }
            },
        ) {
            titleBarExtraAction()
        }
    }
}
