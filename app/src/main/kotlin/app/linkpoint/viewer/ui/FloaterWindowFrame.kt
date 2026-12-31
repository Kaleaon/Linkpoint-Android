package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LcarsDecorativeText
import app.linkpoint.viewer.ui.components.LcarsFloaterElbowRail
import app.linkpoint.viewer.ui.components.MacAquaTrafficLights
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.cyberpunkCornerTicks
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.macAquaGel
import app.linkpoint.viewer.ui.components.macAquaPinstripe
import app.linkpoint.viewer.ui.components.macAquaPorcelainSurface
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.requestFocusSafely
import app.linkpoint.viewer.ui.components.resolveRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.themedBorder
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
    val isSharpBevel = LookResolver.isSharpBevel(layout) || chrome.isBevelFrame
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
    val displayTitle = if (look.uppercaseLabels) title.uppercase() else title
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
    val extraActionReservedWidth = if (hasExtraAction) {
        measuredExtraActionWidthDp ?: FLOATER_EXTRA_ACTION_DEFAULT_WIDTH_DP.dp
    } else {
        0.dp
    }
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
        !chrome.isCyberpunkCornerTicksFrame

    Box(
        modifier = modifier
            .absoluteOffset { IntOffset(offsetXPx - resizeOutsetPx, offsetYPx - resizeOutsetPx) }
            .zIndex(stackIndex.toFloat())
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
            val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
            val isMacAqua = layout.navChrome == NavChrome.MAC_AQUA
            val isGlossChrome = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
            val isFrostedChrome = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
            val titleBarBackground = if (chrome.isGlassChrome && !glassEnabled) {
                chrome.titleBarBackground.copy(alpha = 1f)
            } else {
                chrome.titleBarBackground
            }
            val isMacAquaChrome = chrome.isMacAquaChrome
            val stargateAccentColor = if (isFocused) cs.primary else cs.outlineVariant
            val artDecoAccentColor = (chrome.border?.brush as? SolidColor)?.value
                ?: if (isFocused) cs.primary else cs.outlineVariant
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = chrome.shape,
                containerColor = chrome.windowSurface,
                contentColor = cs.onSurface,
                border = resolveFloaterSurfaceBorder(
                    chrome = chrome,
                    isGlossChrome = isGlossChrome,
                    isFrostedChrome = isFrostedChrome,
                    isGeometricSteppedChrome = isGeometricSteppedChrome,
                ),
                borderColor = null,
                useDefaultBorder = false,
                shadowElevation = effectiveElevation,
                applySurfaceTreatment = !isMacAquaChrome,
                contentPadding = PaddingValues(sharpBevelFrameInset),
                modifier = containerSizeModifier
                    .desktopShadow(spec = chrome.shadow, shape = chrome.shape)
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
                        when {
                            chrome.isStargateTacticalFrame -> {
                                Modifier.stargateTacticalFrameForSurface(
                                    accentColor = stargateAccentColor,
                                    containerColor = if (shaded) titleBarBackground else chrome.windowSurface,
                                    topSurfaceColor = titleBarBackground,
                                    colorScheme = cs,
                                    chamferSize = if (shaded) 4.dp else 6.dp,
                                    showChevronNotches = !shaded && clampedRect.widthDp >= 240,
                                )
                            }

                            isMacAquaChrome -> {
                                Modifier.macAquaPorcelainSurface(
                                    cornerRadius = if (shaded) layout.cornerSmall else layout.cornerMedium,
                                )
                            }

                            chrome.isCyberpunkCornerTicksFrame -> {
                                val tickColors = resolveCyberpunkFloaterTickColors(
                                    colorScheme = cs,
                                    windowSurface = chrome.windowSurface,
                                    titleBarBackground = titleBarBackground,
                                    isFocused = isFocused,
                                    shaded = shaded,
                                    highContrast = LocalLinkpointLook.current.highContrast,
                                )
                                Modifier
                                    .cyberpunkCornerTicks(
                                        color = tickColors.bottomColor,
                                        cutSize = if (shaded) 4.dp else 8.dp,
                                        topColor = tickColors.topColor,
                                    )
                                    .testTag("floater_cyberpunk_frame_$panelId")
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
                        },
                    ),
            ) {
                Column(modifier = containerSizeModifier) {
                    var lastTitlebarTapUptimeMs by remember(panelId) { mutableLongStateOf(0L) }
                    val titlebarFocusShape = chrome.titleBarFocusShape
                    val headerDecorationModifier = when {
                        isSharpBevel -> Modifier

                        isRoundedBevel -> Modifier

                        isFrostedChrome ->
                            Modifier
                                .background(titleBarBackground)
                                .drawBehind {
                                    drawLine(
                                        color = chrome.titleBarForeground.copy(alpha = 0.24f),
                                        start = Offset(0f, 0.5.dp.toPx()),
                                        end = Offset(size.width, 0.5.dp.toPx()),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }

                        isMacAquaChrome || isMacAqua -> Modifier.macAquaPinstripe(
                            base = titleBarBackground,
                            stripeColor = chrome.titleBarForeground,
                        )

                        else -> when (chrome.headerStyle) {
                            DesktopHeaderStyle.GLASS -> Modifier.drawBehind {
                                drawLine(
                                    color = chrome.titleBarForeground.copy(alpha = 0.24f),
                                    start = Offset(0f, 0.5.dp.toPx()),
                                    end = Offset(size.width, 0.5.dp.toPx()),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }

                            DesktopHeaderStyle.RULE -> {
                                val ruleStrokeWidth = resolveRuleHeaderStrokeWidth(
                                    isActive = chrome.isActive,
                                    highContrast = look.highContrast,
                                )
                                Modifier.drawBehind {
                                    val stroke = ruleStrokeWidth.toPx()
                                    drawLine(
                                        color = chrome.headerAccentRuleColor,
                                        start = Offset(0f, size.height - stroke / 2f),
                                        end = Offset(size.width, size.height - stroke / 2f),
                                        strokeWidth = stroke,
                                    )
                                }
                            }

                            DesktopHeaderStyle.EDITORIAL -> {
                                val ruleGeometry = resolveEditorialHeaderRuleGeometry(
                                    chrome = chrome,
                                    shaded = shaded,
                                    highContrast = look.highContrast,
                                )
                                if (ruleGeometry != null) {
                                    Modifier.drawBehind {
                                        val primaryStroke = ruleGeometry.primaryStrokeWidth.toPx()
                                        val secondaryStroke = ruleGeometry.secondaryStrokeWidth.toPx()
                                        val gap = ruleGeometry.gap.toPx()
                                        val inset = ruleGeometry.inset.toPx()
                                        val endX = (size.width - inset).coerceAtLeast(inset)
                                        val secondaryY = size.height - secondaryStroke / 2f
                                        val primaryY = size.height - secondaryStroke - gap - primaryStroke / 2f
                                        drawLine(
                                            color = chrome.headerAccentRuleColor,
                                            start = Offset(inset, primaryY),
                                            end = Offset(endX, primaryY),
                                            strokeWidth = primaryStroke,
                                        )
                                        drawLine(
                                            color = chrome.headerSecondaryRuleColor,
                                            start = Offset(inset, secondaryY),
                                            end = Offset(endX, secondaryY),
                                            strokeWidth = secondaryStroke,
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            }

                            DesktopHeaderStyle.TERMINAL_BAR -> {
                                val ruleStrokeWidth = resolveTerminalBarHeaderRuleStrokeWidth(
                                    chrome = chrome,
                                    shaded = shaded,
                                )
                                if (ruleStrokeWidth > 0.dp) {
                                    Modifier.drawBehind {
                                        val stroke = ruleStrokeWidth.toPx()
                                        drawLine(
                                            color = chrome.headerAccentRuleColor,
                                            start = Offset(0f, size.height - stroke / 2f),
                                            end = Offset(size.width, size.height - stroke / 2f),
                                            strokeWidth = stroke,
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            }

                            DesktopHeaderStyle.GEOMETRIC_STEPPED,
                            DesktopHeaderStyle.LCARS_ELBOW,
                            DesktopHeaderStyle.FLAT,
                            DesktopHeaderStyle.STANDARD,
                            DesktopHeaderStyle.STARGATE_TACTICAL,
                            -> Modifier
                        }
                    }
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
                                if (isMacAquaChrome || isMacAqua || isFrostedChrome) {
                                    Modifier
                                } else {
                                    Modifier.background(titleBarBackground)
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
                                        rect = currentRect,
                                        viewport = currentViewport,
                                        canClose = canClose,
                                        canMinimise = canMinimise,
                                        isCaptured = true,
                                        shaded = currentShaded,
                                        headerHeightDp = currentShadedHeaderHeightDp,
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
                                        var runningRect = currentRect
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
                                                        isMoving = true
                                                        runningRect = currentRect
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
                                                            viewport = currentViewport,
                                                            shaded = currentShaded,
                                                            headerHeightDp = currentShadedHeaderHeightDp,
                                                        )
                                                        runningRect = clamped
                                                        (currentOnTransientRectChange ?: currentOnRectChange).invoke(clamped)
                                                        emittedDragUpdate = true
                                                    }
                                                }
                                            }
                                        } finally {
                                            isMoving = false
                                            if (emittedDragUpdate) {
                                                currentOnRectCommit?.invoke()
                                            }
                                        }
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(chrome.titleBarGap),
                        ) {
                            if (chrome.elbowBadge.visible) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .onSizeChanged { size ->
                                            if (size.width > 0) {
                                                val measured = with(density) { size.width.toDp() }
                                                if (measuredElbowBadgeWidthDp != measured) {
                                                    measuredElbowBadgeWidthDp = measured
                                                }
                                            }
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .widthIn(
                                                min = chrome.elbowBadge.elbowWidth,
                                                max = elbowBadgeLayout.maxBadgeWidth,
                                            )
                                            .clip(chrome.elbowBadge.shape)
                                            .background(chrome.elbowBadge.background, chrome.elbowBadge.shape)
                                            .padding(horizontal = elbowBadgeHorizontalPadding)
                                            .clearAndSetSemantics {
                                                testTag = "floater_elbow_badge_$panelId"
                                                this[LcarsDecorativeLabelKey] = chrome.elbowBadge.label
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LcarsDecorativeText(
                                            text = chrome.elbowBadge.label,
                                            style = elbowBadgeLayout.labelStyle,
                                            color = chrome.elbowBadge.foreground,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (elbowBadgeLayout.hasSeparator) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .width(chrome.elbowBadge.separatorWidth)
                                                .background(chrome.elbowBadge.separatorColor)
                                                .testTag("floater_elbow_separator_$panelId"),
                                        )
                                    }
                                }
                            }
                            if (isMacAqua && !useTrafficLightControls) {
                                MacAquaTrafficLights()
                            }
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
                            Text(
                                text = renderedTitle,
                                style = titleTextStyle,
                                color = chrome.titleBarForeground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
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
                        if (titleBarExtraAction != null) {
                            Box(
                                modifier = Modifier.onSizeChanged { size ->
                                    if (size.width > 0) {
                                        val measured = with(density) { size.width.toDp() }
                                        if (measuredExtraActionWidthDp != measured) {
                                            measuredExtraActionWidthDp = measured
                                        }
                                    }
                                },
                            ) {
                                titleBarExtraAction()
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (useCompactOverflow) {
                                Box {
                                    FloaterCaptionButton(
                                        chrome = chrome,
                                        icon = LinkpointIcons.Action.MoreVertical,
                                        contentDescription = moreActionsCd,
                                        stateDescription = overflowStateDescription,
                                        chromeTestTag = "floater_overflow_chrome_$panelId",
                                        sound = UiInteractionSound.SELECTION_TICK,
                                        onClick = {
                                            onFocus()
                                            if (overflowMenuOpen) {
                                                overflowMenuOpen = false
                                                shouldRestoreOverflowTriggerFocus = true
                                            } else {
                                                overflowMenuOpen = true
                                            }
                                        },
                                        modifier = Modifier
                                            .focusRequester(overflowTriggerFocusRequester)
                                            .testTag("floater_overflow_$panelId"),
                                    )
                                    ThemedDropdownMenu(
                                        expanded = overflowMenuOpen,
                                        onDismissRequest = {
                                            overflowMenuOpen = false
                                            shouldRestoreOverflowTriggerFocus = true
                                        },
                                        modifier = Modifier.testTag("floater_overflow_menu_$panelId"),
                                    ) {
                                        ThemedDropdownMenuItem(
                                            text = { Text(text = geometryCd) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.MoveObject,
                                                    contentDescription = null,
                                                )
                                            },
                                            playInteractionSound = false,
                                            stateDescription = geometryStateDescription,
                                            onClick = {
                                                onFocus()
                                                overflowMenuOpen = false
                                                geometryPopoverOpen = true
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                                .testTag("floater_overflow_geometry_$panelId"),
                                        )
                                        ThemedDropdownMenuItem(
                                            text = { Text(text = shadeCd) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
                                                    contentDescription = null,
                                                )
                                            },
                                            stateDescription = shadeStateDescription,
                                            sound = UiInteractionSound.SELECTION_TICK,
                                            onClick = {
                                                onFocus()
                                                overflowMenuOpen = false
                                                shouldRestoreOverflowTriggerFocus = true
                                                onToggleShade()
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                                .testTag("floater_overflow_shade_$panelId"),
                                        )
                                        if (canMinimise) {
                                            ThemedDropdownMenuItem(
                                                text = { Text(text = minimiseCd) },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Action.Decrease,
                                                        contentDescription = null,
                                                    )
                                                },
                                                sound = UiInteractionSound.DRAWER_CLOSE,
                                                onClick = {
                                                    overflowMenuOpen = false
                                                    shouldRestoreOverflowTriggerFocus = false
                                                    onMinimise()
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = minTouchTarget, minHeight = minTouchTarget)
                                                    .testTag("floater_overflow_minimise_$panelId"),
                                            )
                                        }
                                    }
                                    if (geometryPopoverOpen) {
                                        DesktopWindowGeometryPopover(
                                            panelId = panelId,
                                            windowTitle = title,
                                            rect = currentRect,
                                            viewport = currentViewport,
                                            onFocus = { currentOnFocus() },
                                            onRectChange = { updated -> currentOnRectChange(updated) },
                                            onReset = onResetGeometry,
                                            onDismiss = {
                                                geometryPopoverOpen = false
                                                shouldRestoreGeometryTriggerFocus = true
                                            },
                                            shaded = shaded,
                                            headerHeightDp = shadedHeaderHeightDp,
                                        )
                                    }
                                }
                                if (canClose && !useTrafficLightControls) {
                                    FloaterCaptionButton(
                                        chrome = chrome,
                                        icon = LinkpointIcons.Action.Close,
                                        contentDescription = closeCd,
                                        chromeTestTag = "floater_close_chrome_$panelId",
                                        sound = UiInteractionSound.DRAWER_CLOSE,
                                        onClick = onClose,
                                        modifier = Modifier.testTag("floater_close_$panelId"),
                                    )
                                }
                            } else {
                                Box {
                                    FloaterCaptionButton(
                                        chrome = chrome,
                                        icon = LinkpointIcons.Action.MoveObject,
                                        contentDescription = geometryCd,
                                        stateDescription = geometryStateDescription,
                                        chromeTestTag = "floater_geometry_chrome_$panelId",
                                        sound = if (geometryPopoverOpen) UiInteractionSound.DRAWER_CLOSE else null,
                                        onClick = {
                                            onFocus()
                                            if (geometryPopoverOpen) {
                                                geometryPopoverOpen = false
                                                shouldRestoreGeometryTriggerFocus = true
                                            } else {
                                                geometryPopoverOpen = true
                                            }
                                        },
                                        modifier = Modifier
                                            .focusRequester(geometryTriggerFocusRequester)
                                            .testTag("floater_geometry_$panelId"),
                                    )
                                    if (geometryPopoverOpen) {
                                        DesktopWindowGeometryPopover(
                                            panelId = panelId,
                                            windowTitle = title,
                                            rect = currentRect,
                                            viewport = currentViewport,
                                            onFocus = { currentOnFocus() },
                                            onRectChange = { updated -> currentOnRectChange(updated) },
                                            onReset = onResetGeometry,
                                            onDismiss = {
                                                geometryPopoverOpen = false
                                                shouldRestoreGeometryTriggerFocus = true
                                            },
                                            shaded = shaded,
                                            headerHeightDp = shadedHeaderHeightDp,
                                        )
                                    }
                                }
                                if (!useTrafficLightControls) {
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
                                }
                            }
                        }
                    }
                    if (!shaded) {
                        if (isGeometricSteppedChrome) {
                            ArtDecoRuleHeaderDivider(
                                modifier = Modifier.testTag("floater_art_deco_divider_$panelId"),
                                fallbackAccent = artDecoAccentColor,
                                isFocused = isFocused,
                                surfaceBackground = chrome.windowSurface,
                            )
                        } else if (chrome.headerStyle == DesktopHeaderStyle.STARGATE_TACTICAL) {
                            val stargateRuleGeometry = resolveStargateHeaderRuleGeometry(
                                chrome = chrome,
                                shaded = shaded,
                                highContrast = look.highContrast,
                            )
                            if (stargateRuleGeometry != null) {
                                StargateTacticalFloaterHeaderDivider(
                                    panelId = panelId,
                                    chrome = chrome,
                                    geometry = stargateRuleGeometry,
                                    highContrast = look.highContrast,
                                )
                            }
                        } else if (shouldEmitFloaterHeaderDivider(chrome.headerStyle)) {
                            ThemedHorizontalDivider(
                                modifier = Modifier.testTag("floater_header_divider_$panelId"),
                            )
                        }
                        val elbowSpineWidth = if (chrome.showElbowBar) {
                            (chrome.elbowWidth / 4f).coerceAtLeast(elbowBadgeHorizontalPadding)
                        } else {
                            0.dp
                        }
                        val elbowInnerRadius = if (chrome.showElbowBar) {
                            look.lcars.panelSpineInnerRadius.coerceAtLeast(0.dp)
                        } else {
                            0.dp
                        }
                        val elbowBarWidth = if (chrome.showElbowBar) {
                            val maxElbowBarWidth = chrome.elbowWidth.coerceAtLeast(elbowSpineWidth)
                            (elbowSpineWidth + elbowInnerRadius).coerceAtMost(maxElbowBarWidth)
                        } else {
                            0.dp
                        }
                        val floaterBodyWidthDp = (clampedRect.widthDp.dp - sharpBevelFrameInset * 2 - elbowBarWidth)
                            .coerceAtLeast(0.dp)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        ) {
                            if (chrome.showElbowBar) {
                                LcarsFloaterElbowRail(
                                    color = chrome.elbowBadge.background,
                                    spineWidth = elbowSpineWidth,
                                    innerRadius = elbowInnerRadius,
                                    railWidth = elbowBarWidth,
                                    modifier = Modifier.testTag("floater_elbow_bar_$panelId"),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("floater_body_$panelId"),
                            ) {
                                CompositionLocalProvider(
                                    LocalCompactNavBarAvailableWidth provides floaterBodyWidthDp,
                                    LocalTonalContainerTier provides resolveTonalSurfaceTier(
                                        containerColor = chrome.windowSurface,
                                        colorScheme = cs,
                                        fallback = LocalTonalContainerTier.current,
                                    ),
                                ) {
                                    content()
                                }
                            }
                        }
                    }
                }
            }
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

internal val MacAquaTrafficLightVisibleGlyphKey =
    SemanticsPropertyKey<MacAquaTrafficLightGlyph?>("MacAquaTrafficLightVisibleGlyph")

private data class MacAquaTrafficLightSlot(
    val dotColor: Color,
    val contentDescription: String,
    val stateDescription: String? = null,
    val chromeTestTag: String,
    val testTag: String,
    val sound: UiInteractionSound,
    val glyph: MacAquaTrafficLightGlyph,
    val interactionSource: MutableInteractionSource,
    val onClick: () -> Unit,
)

@Composable
private fun FloaterAquaTrafficLightsRow(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    isFocused: Boolean,
    shaded: Boolean,
    canClose: Boolean,
    canMinimise: Boolean,
    closeCd: String,
    minimiseCd: String,
    shadeCd: String,
    shadeStateDescription: String,
    onClose: () -> Unit,
    onMinimise: () -> Unit,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    showShade: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val layoutDirection = LocalLayoutDirection.current
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)

    val rowInteractionSource = remember(panelId) { MutableInteractionSource() }
    val isClusterHovered by rowInteractionSource.collectIsHoveredAsState()
    val closeInteractionSource = remember(panelId) { MutableInteractionSource() }
    val minimiseInteractionSource = remember(panelId) { MutableInteractionSource() }
    val shadeInteractionSource = remember(panelId) { MutableInteractionSource() }

    val slots = buildList {
        if (canClose) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) cs.error else cs.outlineVariant,
                    contentDescription = closeCd,
                    chromeTestTag = "floater_close_chrome_$panelId",
                    testTag = "floater_close_$panelId",
                    sound = UiInteractionSound.DRAWER_CLOSE,
                    glyph = MacAquaTrafficLightGlyph.CLOSE,
                    interactionSource = closeInteractionSource,
                    onClick = onClose,
                ),
            )
        }
        if (canMinimise) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) lp.warn else cs.outlineVariant,
                    contentDescription = minimiseCd,
                    chromeTestTag = "floater_minimise_chrome_$panelId",
                    testTag = "floater_minimise_$panelId",
                    sound = UiInteractionSound.DRAWER_CLOSE,
                    glyph = MacAquaTrafficLightGlyph.MINIMISE,
                    interactionSource = minimiseInteractionSource,
                    onClick = onMinimise,
                ),
            )
        }
        if (showShade) {
            add(
                MacAquaTrafficLightSlot(
                    dotColor = if (isFocused) lp.ok else cs.outlineVariant,
                    contentDescription = shadeCd,
                    stateDescription = shadeStateDescription,
                    chromeTestTag = "floater_shade_chrome_$panelId",
                    testTag = "floater_shade_$panelId",
                    sound = UiInteractionSound.SELECTION_TICK,
                    glyph = if (shaded) {
                        MacAquaTrafficLightGlyph.SHADE_EXPAND
                    } else {
                        MacAquaTrafficLightGlyph.SHADE_COLLAPSE
                    },
                    interactionSource = shadeInteractionSource,
                    onClick = {
                        onFocus()
                        onToggleShade()
                    },
                ),
            )
        }
    }
    if (slots.isEmpty()) return

    val currentSlots by rememberUpdatedState(slots)
    val showClusterGlyphs = !isFocused || isClusterHovered
    val look = LocalLinkpointLook.current
    val minTouchTarget = look.densityTokens.minTouchTarget
    val orbPitch = MAC_AQUA_ORB_DIAMETER + MAC_AQUA_ORB_GAP
    val leadingInset = chrome.titleBarPadding.calculateStartPadding(layoutDirection)
    val clusterWidth = resolveMacAquaTrafficLightClusterWidth(slots.size)
    val minChildX = -leadingInset
    val maxChildX = maxOf(
        minChildX,
        2.dp,
        clusterWidth + chrome.titleBarGap - minTouchTarget + 2.dp,
    )
    val slotOffsets = slots.indices.map { index ->
        val orbLeft = orbPitch * index
        val orbCenter = orbLeft + (MAC_AQUA_ORB_DIAMETER / 2)
        val rawChildX = orbCenter - (minTouchTarget / 2)
        val childX = rawChildX.coerceIn(minChildX, maxChildX)
        val orbStartPadding = (orbLeft - childX).coerceAtLeast(0.dp)
        childX to orbStartPadding
    }

    Box(
        modifier = Modifier
            .hoverable(interactionSource = rowInteractionSource)
            .then(
                if (slots.size > 1) {
                    Modifier.pointerInput(panelId, slots.size, layoutDirection) {
                        val orbDiameterPx = MAC_AQUA_ORB_DIAMETER.toPx()
                        val orbGapPx = MAC_AQUA_ORB_GAP.toPx()
                        val isRtl = layoutDirection == LayoutDirection.Rtl
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                            if (!isPrimaryOrTouchPointerPress(down, currentEvent.buttons)) {
                                return@awaitEachGesture
                            }
                            val activeSlots = currentSlots
                            val slotIndex = resolveMacAquaTrafficLightSlotIndex(
                                xPx = down.position.x,
                                slotCount = activeSlots.size,
                                orbDiameterPx = orbDiameterPx,
                                orbGapPx = orbGapPx,
                                layoutWidthPx = size.width.toFloat(),
                                isRtl = isRtl,
                            )
                            val slot = activeSlots.getOrNull(slotIndex) ?: return@awaitEachGesture
                            down.consume()
                            val press = PressInteraction.Press(down.position)
                            val _ = slot.interactionSource.tryEmit(press)
                            var releasedInSlot = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        val inVerticalBounds = change.position.y in 0f..size.height.toFloat()
                                        val inHorizontalBounds = change.position.x in 0f..size.width.toFloat()
                                        val releaseSlotIndex = resolveMacAquaTrafficLightSlotIndex(
                                            xPx = change.position.x,
                                            slotCount = currentSlots.size,
                                            orbDiameterPx = orbDiameterPx,
                                            orbGapPx = orbGapPx,
                                            layoutWidthPx = size.width.toFloat(),
                                            isRtl = isRtl,
                                        )
                                        releasedInSlot = inVerticalBounds &&
                                            inHorizontalBounds &&
                                            releaseSlotIndex == slotIndex
                                        change.consume()
                                        break
                                    }
                                    change.consume()
                                }
                            } finally {
                                val _ = slot.interactionSource.tryEmit(
                                    if (releasedInSlot) {
                                        PressInteraction.Release(press)
                                    } else {
                                        PressInteraction.Cancel(press)
                                    },
                                )
                            }
                            if (releasedInSlot) {
                                currentPerformUiAudio(slot.sound)
                                slot.onClick()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .testTag("floater_aqua_traffic_lights_$panelId"),
    ) {
        Layout(
            modifier = Modifier.testTag("floater_aqua_traffic_lights_allow_sibling_overlap_$panelId"),
            content = {
                slots.forEachIndexed { index, slot ->
                    val (_, orbStartPadding) = slotOffsets[index]
                    MacAquaTrafficLightButton(
                        chrome = chrome,
                        dotColor = slot.dotColor,
                        contentDescription = slot.contentDescription,
                        stateDescription = slot.stateDescription,
                        chromeTestTag = slot.chromeTestTag,
                        sound = slot.sound,
                        orbAlignment = Alignment.CenterStart,
                        orbPadding = PaddingValues(start = orbStartPadding),
                        glyph = slot.glyph,
                        forceShowGlyph = showClusterGlyphs,
                        interactionSource = slot.interactionSource,
                        onClick = slot.onClick,
                        modifier = Modifier.testTag(slot.testTag),
                    )
                }
            },
        ) { measurables, constraints ->
            val clusterWidthPx = clusterWidth.roundToPx()
            val childConstraints = constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity)
            val placeables = measurables.map { it.measure(childConstraints) }
            val layoutHeight = placeables.maxOfOrNull { it.height } ?: 0
            layout(width = clusterWidthPx, height = layoutHeight) {
                placeables.forEachIndexed { index, placeable ->
                    val (childX, _) = slotOffsets[index]
                    val x = childX.roundToPx()
                    val y = (layoutHeight - placeable.height) / 2
                    placeable.placeRelative(x = x, y = y)
                }
            }
        }
    }
}

@Composable
private fun FloaterStandardCaptionButtons(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    shaded: Boolean,
    canMinimise: Boolean,
    canClose: Boolean,
    shadeCd: String,
    shadeStateDescription: String,
    minimiseCd: String,
    closeCd: String,
    onFocus: () -> Unit,
    onToggleShade: () -> Unit,
    onMinimise: () -> Unit,
    onClose: () -> Unit,
) {
    FloaterCaptionButton(
        chrome = chrome,
        icon = if (shaded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronUp,
        contentDescription = shadeCd,
        stateDescription = shadeStateDescription,
        chromeTestTag = "floater_shade_chrome_$panelId",
        sound = UiInteractionSound.SELECTION_TICK,
        onClick = {
            onFocus()
            onToggleShade()
        },
        modifier = Modifier.testTag("floater_shade_$panelId"),
    )
    if (canMinimise) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Decrease,
            contentDescription = minimiseCd,
            chromeTestTag = "floater_minimise_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onMinimise,
            modifier = Modifier.testTag("floater_minimise_$panelId"),
        )
    }
    if (canClose) {
        FloaterCaptionButton(
            chrome = chrome,
            icon = LinkpointIcons.Action.Close,
            contentDescription = closeCd,
            chromeTestTag = "floater_close_chrome_$panelId",
            sound = UiInteractionSound.DRAWER_CLOSE,
            onClick = onClose,
            modifier = Modifier.testTag("floater_close_$panelId"),
        )
    }
}

@Composable
private fun MacAquaTrafficLightButton(
    chrome: ResolvedFloaterChrome,
    dotColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
    glyph: MacAquaTrafficLightGlyph? = null,
    forceShowGlyph: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = LocalLinkpointLook.current
    val minTouchTarget = look.densityTokens.minTouchTarget

    MacAquaTrafficLightOrbButton(
        dotColor = dotColor,
        rimBackground = chrome.titleBarBackground,
        contentDescription = contentDescription,
        onClick = onClick,
        modifier = modifier,
        minWidth = minTouchTarget,
        minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
        enforceMinimumInteractiveSize = true,
        stateDescription = stateDescription,
        chromeTestTag = chromeTestTag,
        sound = sound,
        orbAlignment = orbAlignment,
        orbPadding = orbPadding,
        glyph = glyph,
        forceShowGlyph = forceShowGlyph,
        interactionSource = interactionSource,
    )
}

/**
 * Interactive Mac OS X Aqua circular gel orb button with a `12.dp` gel sphere, WCAG AA chrome
 * contrast rim, stateful contrast-calibrated glyph, keyboard focus ring, and minimum touch target
 * hit box. Shared between [FloaterWindowFrame] traffic-light controls and [DesktopCameraHud] close
 * chrome.
 */
internal fun resolveMacAquaTrafficLightRimColor(
    outline: Color,
    rimBackground: Color,
    policy: MacAquaAccessibilityPolicy,
): Color = ColorContrast.ensureMinContrast(
    fg = outline,
    bg = rimBackground,
    minRatio = policy.chromeFloor,
)

private fun DrawScope.drawMacAquaTrafficLightGlyph(
    glyph: MacAquaTrafficLightGlyph,
    color: Color,
) {
    val strokeWidth = 1.35.dp.toPx().coerceAtLeast(1.25f)
    val w = size.width
    val h = size.height
    when (glyph) {
        MacAquaTrafficLightGlyph.CLOSE -> {
            drawLine(
                color = color,
                start = Offset(w * 0.30f, h * 0.30f),
                end = Offset(w * 0.70f, h * 0.70f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset(w * 0.70f, h * 0.30f),
                end = Offset(w * 0.30f, h * 0.70f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.MINIMISE -> {
            drawLine(
                color = color,
                start = Offset(w * 0.26f, h * 0.50f),
                end = Offset(w * 0.74f, h * 0.50f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.SHADE_COLLAPSE -> {
            val apex = Offset(w * 0.50f, h * 0.36f)
            drawLine(
                color = color,
                start = Offset(w * 0.28f, h * 0.58f),
                end = apex,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = apex,
                end = Offset(w * 0.72f, h * 0.58f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }

        MacAquaTrafficLightGlyph.SHADE_EXPAND -> {
            val apex = Offset(w * 0.50f, h * 0.64f)
            drawLine(
                color = color,
                start = Offset(w * 0.28f, h * 0.42f),
                end = apex,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = apex,
                end = Offset(w * 0.72f, h * 0.42f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun MacAquaTrafficLightOrbButton(
    dotColor: Color,
    rimBackground: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    minHeight: Dp = LocalLinkpointLook.current.densityTokens.minTouchTarget,
    enforceMinimumInteractiveSize: Boolean = false,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    orbAlignment: Alignment = Alignment.Center,
    orbPadding: PaddingValues = PaddingValues(0.dp),
    glyph: MacAquaTrafficLightGlyph? = null,
    forceShowGlyph: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
) {
    val look = LocalLinkpointLook.current
    val lp = LocalLinkpoint.current
    val cs = MaterialTheme.colorScheme
    val glassEnabled = LocalGlassEffectsEnabled.current
    val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = glassEnabled)
    val stateTokens = rememberThemedControlStateTokens()
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isHovered by resolvedInteractionSource.collectIsHoveredAsState()
    val isPressed by resolvedInteractionSource.collectIsPressedAsState()
    val isKeyboardFocused by resolvedInteractionSource.collectIsFocusedAsState()
    val visibleGlyph = glyph?.takeIf {
        forceShowGlyph ||
            isHovered ||
            isPressed ||
            isKeyboardFocused ||
            aquaPolicy.highContrast
    }
    val rimColor = resolveMacAquaTrafficLightRimColor(
        outline = cs.outline,
        rimBackground = rimBackground,
        policy = aquaPolicy,
    )
    val glyphColor = resolveMacAquaTrafficLightGlyphColor(
        dotColor = dotColor,
        preferred = cs.onSurface,
        policy = aquaPolicy,
    )

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minWidth,
                minHeight = minHeight,
            )
            .then(
                if (enforceMinimumInteractiveSize) {
                    Modifier.minimumInteractiveComponentSize()
                } else {
                    Modifier
                },
            )
            .semantics {
                this.contentDescription = contentDescription
                if (stateDescription != null) {
                    this.stateDescription = stateDescription
                }
                this[MacAquaTrafficLightVisibleGlyphKey] = visibleGlyph
            }
            .linkpointFocusable(
                shape = look.buttonShape,
                interactionSource = resolvedInteractionSource,
            )
            .hoverable(interactionSource = resolvedInteractionSource)
            .themedPointerHoverIcon(enabled = true, icon = PointerIcon.Hand)
            .audioClickable(
                interactionSource = resolvedInteractionSource,
                indication = null,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = orbAlignment,
    ) {
        Box(
            modifier = Modifier
                .padding(orbPadding)
                .size(MAC_AQUA_ORB_DIAMETER)
                .clip(look.statusDotShape)
                .macAquaGel(
                    base = dotColor,
                    highlight = lp.specularHighlight,
                    cornerRadius = 6.dp,
                )
                .themedBorder(width = 0.5.dp, color = rimColor, shape = look.statusDotShape)
                .themedInteractiveStateOverlay(
                    tokens = stateTokens,
                    shape = look.statusDotShape,
                    enabled = true,
                    hovered = isHovered,
                    pressed = isPressed,
                    drawBorder = false,
                )
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (visibleGlyph != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawMacAquaTrafficLightGlyph(
                        glyph = visibleGlyph,
                        color = glyphColor,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FloaterCaptionButton(
    chrome: ResolvedFloaterChrome,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    stateDescription: String? = null,
    chromeTestTag: String? = null,
    sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
) {
    val look = LocalLinkpointLook.current
    val layout = LocalLinkpointLayout.current
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val minTouchTarget = look.densityTokens.minTouchTarget
    val useSharpBevel = chrome.actionButtonUseBevel || chrome.actionButtonStyle == FloaterActionButtonStyle.BEVEL
    val useRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !useSharpBevel
    val buttonBackground = chrome.actionButtonBackground
    val buttonForeground = chrome.actionButtonForeground
    val buttonAlpha = if (enabled) chrome.actionButtonAlpha else stateTokens.disabledAlpha
    val visualBorder = when {
        useSharpBevel -> null

        chrome.actionButtonBorderWidth > 0.dp -> look.borderStroke(
            color = buttonForeground,
            width = chrome.actionButtonBorderWidth,
        )

        else -> null
    }
    val iconSize = if (useSharpBevel) {
        16.dp
    } else {
        14.dp
    }

    Box(
        modifier = modifier
            .defaultMinSize(
                minWidth = minTouchTarget,
                minHeight = maxOf(minTouchTarget, chrome.actionButtonSize, chrome.titleBarHeight),
            )
            .minimumInteractiveComponentSize()
            .then(
                if (stateDescription != null) {
                    Modifier.semantics { this.stateDescription = stateDescription }
                } else {
                    Modifier
                },
            )
            .linkpointFocusable(
                shape = chrome.actionButtonShape,
                interactionSource = interactionSource,
            )
            .then(
                if (enabled) {
                    Modifier.hoverable(interactionSource = interactionSource, enabled = true)
                } else {
                    Modifier
                },
            )
            .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand)
            .audioClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                sound = sound,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = chrome.actionButtonShape,
            containerColor = buttonBackground,
            contentColor = buttonForeground,
            border = visualBorder,
            borderColor = null,
            useDefaultBorder = false,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            applySurfaceTreatment = false,
            modifier = Modifier
                .size(chrome.actionButtonSize)
                .alpha(buttonAlpha)
                .themedInteractiveStateOverlay(
                    tokens = stateTokens,
                    shape = chrome.actionButtonShape,
                    enabled = enabled,
                    hovered = isHovered,
                    pressed = isPressed,
                    borderWidth = look.controlBorderWidth,
                    drawBorder = !useSharpBevel && !useRoundedBevel,
                )
                .then(
                    if (chromeTestTag != null) {
                        Modifier.testTag(chromeTestTag)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            useSharpBevel -> if (look.retroControlBevel.enabled) {
                                Modifier.retroBevelChrome(
                                    look = look,
                                    polarity = resolveRetroBevelPolarity(pressed = isPressed),
                                )
                            } else {
                                Modifier.bevel3DFrame(raised = !isPressed, thickness = 1.5.dp)
                            }

                            useRoundedBevel -> Modifier.roundedTactileBevel(
                                cornerRadius = look.desktopAdaptation.windowChrome.controlRadius
                                    .takeIf { it > 0.dp }
                                    ?: layout.cornerSmall,
                                raised = !isPressed,
                                drawRim = visualBorder == null,
                                enabled = enabled,
                            )

                            else -> Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = buttonForeground,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}
