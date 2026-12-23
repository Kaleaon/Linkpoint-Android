package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.linkpoint.viewer.R
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.buildFloaterMoveCustomActions
import app.linkpoint.viewer.ui.components.buildFloaterResizeCustomActions
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import kotlin.math.roundToInt

private const val KEYBOARD_STEP_DP = 16
private const val KEYBOARD_FAST_STEP_DP = 48

/**
 * Pure keyboard handler for floating window movement (`Arrow` keys), resizing (`Shift + Arrow`
 * keys), and closing (`Escape`).
 */
internal fun handleFloaterKeyEvent(
    event: KeyEvent,
    rect: LpRect,
    viewport: LpViewport,
    canClose: Boolean,
    resizeOnly: Boolean = false,
    onRectChange: (LpRect) -> Unit,
    onClose: () -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape && canClose) {
        onClose()
        return true
    }
    val step = if (event.isAltPressed) KEYBOARD_FAST_STEP_DP else KEYBOARD_STEP_DP
    val isResize = resizeOnly || event.isShiftPressed
    val next = when (event.key) {
        Key.DirectionLeft -> if (isResize) rect.copy(widthDp = rect.widthDp - step) else rect.copy(xDp = rect.xDp - step)
        Key.DirectionRight -> if (isResize) rect.copy(widthDp = rect.widthDp + step) else rect.copy(xDp = rect.xDp + step)
        Key.DirectionUp -> if (isResize) rect.copy(heightDp = rect.heightDp - step) else rect.copy(yDp = rect.yDp - step)
        Key.DirectionDown -> if (isResize) rect.copy(heightDp = rect.heightDp + step) else rect.copy(yDp = rect.yDp + step)
        else -> return false
    }
    val clamped = LayoutPackStateController.enforceFloaterRect(next, viewport)
    if (clamped != rect) {
        onRectChange(clamped)
    }
    return true
}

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
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val performUiAudio = rememberUiAudioPerformer()

    val currentRect by rememberUpdatedState(rect)
    val currentViewport by rememberUpdatedState(viewport)
    val currentOnFocus by rememberUpdatedState(onFocus)
    val currentOnRectChange by rememberUpdatedState(onRectChange)
    val currentOnToggleShade by rememberUpdatedState(onToggleShade)
    val currentOnClose by rememberUpdatedState(onClose)

    var dragAccumX by remember(panelId) { mutableFloatStateOf(0f) }
    var dragAccumY by remember(panelId) { mutableFloatStateOf(0f) }
    var resizeAccumW by remember(panelId) { mutableFloatStateOf(0f) }
    var resizeAccumH by remember(panelId) { mutableFloatStateOf(0f) }

    val displayTitle = if (look.uppercaseLabels) title.uppercase() else title
    val headerHeightDp = LpLayoutModel.HEADER_STRIP_DP.dp
    val clampedRect = LayoutPackStateController.enforceFloaterRect(rect, viewport)
    val initialClampedRect = remember(panelId) { clampedRect }
    var geometryPopoverOpen by remember(panelId) { mutableStateOf(false) }
    var shouldRestoreGeometryTriggerFocus by remember(panelId) { mutableStateOf(false) }
    val geometryTriggerFocusRequester = remember(panelId) { FocusRequester() }

    LaunchedEffect(geometryPopoverOpen, shouldRestoreGeometryTriggerFocus) {
        if (!geometryPopoverOpen && shouldRestoreGeometryTriggerFocus) {
            shouldRestoreGeometryTriggerFocus = false
            geometryTriggerFocusRequester.requestFocus()
        }
    }

    val effectiveHeightDp = if (shaded) headerHeightDp else clampedRect.heightDp.dp
    val titlebarCd = stringResource(R.string.desktop_floater_titlebar_cd, title)
    val geometryCd = stringResource(R.string.desktop_floater_geometry_cd, title)
    val expandedStateLabel = stringResource(R.string.a11y_state_expanded)
    val collapsedStateLabel = stringResource(R.string.a11y_state_collapsed)
    val geometryStateDescription = if (geometryPopoverOpen) expandedStateLabel else collapsedStateLabel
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

    val moveCustomActions = buildFloaterMoveCustomActions(
        moveLeftLabel = moveLeftLabel,
        moveRightLabel = moveRightLabel,
        moveUpLabel = moveUpLabel,
        moveDownLabel = moveDownLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
    )
    val resizeCustomActions = buildFloaterResizeCustomActions(
        widerLabel = widerLabel,
        narrowerLabel = narrowerLabel,
        tallerLabel = tallerLabel,
        shorterLabel = shorterLabel,
        currentRect = { currentRect },
        currentViewport = { currentViewport },
        onFocus = { currentOnFocus() },
        onRectChange = { updated -> currentOnRectChange(updated) },
    )

    val offsetXPx = with(density) { clampedRect.xDp.dp.roundToPx() }
    val offsetYPx = with(density) { clampedRect.yDp.dp.roundToPx() }

    Box(
        modifier = modifier
            .offset { IntOffset(offsetXPx, offsetYPx) }
            .zIndex(stackIndex.toFloat())
            .width(clampedRect.widthDp.dp)
            .height(effectiveHeightDp)
            .accessibleOverlayPane(title)
            .onFocusChanged { focusState ->
                if (focusState.hasFocus) currentOnFocus()
            }
            .linkpointFocusable(shape = look.panelShape)
            .onKeyEvent { event ->
                handleFloaterKeyEvent(
                    event = event,
                    rect = currentRect,
                    viewport = currentViewport,
                    canClose = canClose,
                    onRectChange = currentOnRectChange,
                    onClose = currentOnClose,
                )
            }
            .pointerInput(panelId) {
                awaitEachGesture {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press) {
                        currentOnFocus()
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
            }
            .testTag("desktop_floater_$panelId"),
    ) {
        val listSpacing = look.listSpacing
        ThemedSurface(
            role = ThemedSurfaceRole.PANEL,
            shape = look.panelShape,
            containerColor = look.panelSurface,
            contentColor = cs.onSurface,
            borderColor = if (isFocused) cs.primary else look.controlBorder,
            shadowElevation = look.cardElevation,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                var lastTitlebarTapUptimeMs by remember(panelId) { mutableLongStateOf(0L) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeightDp)
                        .background(if (isFocused) look.headerBackground else look.recessedSurface)
                        .padding(start = 12.dp, end = 4.dp)
                        .linkpointFocusable(shape = look.panelShape)
                        .semantics {
                            contentDescription = titlebarCd
                            customActions = moveCustomActions
                        }
                        .onKeyEvent { event ->
                            handleFloaterKeyEvent(
                                event = event,
                                rect = currentRect,
                                viewport = currentViewport,
                                canClose = canClose,
                                onRectChange = currentOnRectChange,
                                onClose = currentOnClose,
                            )
                        }
                        .pointerInput(panelId) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                currentOnFocus()
                                dragAccumX = 0f
                                dragAccumY = 0f
                                var dragged = false
                                var totalDragPx = 0f
                                val slopPx = viewConfiguration.touchSlop
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (!dragged) {
                                            val nowMs = change.uptimeMillis
                                            val isDoubleTap = lastTitlebarTapUptimeMs > 0L &&
                                                (nowMs - lastTitlebarTapUptimeMs) in 1L..viewConfiguration.doubleTapTimeoutMillis
                                            if (isDoubleTap) {
                                                lastTitlebarTapUptimeMs = 0L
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
                                            val next = currentRect.copy(
                                                xDp = currentRect.xDp + dx,
                                                yDp = currentRect.yDp + dy,
                                            )
                                            currentOnRectChange(
                                                LayoutPackStateController.enforceFloaterRect(next, currentViewport),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        .testTag("floater_titlebar_$panelId"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(listSpacing / 2),
                ) {
                    val headerTint = if (isFocused) look.headerForeground else cs.onSurface
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = headerTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading()
                            .testTag("floater_title_$panelId"),
                    )
                    Box {
                        ThemedIconButton(
                            onClick = {
                                performUiAudio(UiInteractionSound.SELECTION_TICK)
                                onFocus()
                                if (geometryPopoverOpen) {
                                    geometryPopoverOpen = false
                                    shouldRestoreGeometryTriggerFocus = true
                                } else {
                                    geometryPopoverOpen = true
                                }
                            },
                            stateDescription = geometryStateDescription,
                            playInteractionSound = false,
                            modifier = Modifier
                                .focusRequester(geometryTriggerFocusRequester)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("floater_geometry_$panelId"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.OpenWith,
                                contentDescription = geometryCd,
                                tint = headerTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (geometryPopoverOpen) {
                            DesktopWindowGeometryPopover(
                                panelId = panelId,
                                windowTitle = title,
                                rect = currentRect,
                                viewport = currentViewport,
                                onFocus = { currentOnFocus() },
                                onRectChange = { updated -> currentOnRectChange(updated) },
                                onReset = {
                                    if (onResetRect != null) {
                                        onResetRect()
                                    } else {
                                        currentOnRectChange(
                                            LayoutPackStateController.enforceFloaterRect(
                                                initialClampedRect,
                                                currentViewport,
                                            ),
                                        )
                                    }
                                },
                                onDismiss = {
                                    geometryPopoverOpen = false
                                    shouldRestoreGeometryTriggerFocus = true
                                },
                            )
                        }
                    }
                    ThemedIconButton(
                        onClick = {
                            performUiAudio(UiInteractionSound.SELECTION_TICK)
                            onFocus()
                            onToggleShade()
                        },
                        stateDescription = shadeStateDescription,
                        playInteractionSound = false,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("floater_shade_$panelId"),
                    ) {
                        Icon(
                            imageVector = if (shaded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                            contentDescription = shadeCd,
                            tint = headerTint,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (canMinimise) {
                        ThemedIconButton(
                            onClick = {
                                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                                onMinimise()
                            },
                            playInteractionSound = false,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("floater_minimise_$panelId"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = minimiseCd,
                                tint = headerTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (canClose) {
                        ThemedIconButton(
                            onClick = {
                                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                                onClose()
                            },
                            playInteractionSound = false,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("floater_close_$panelId"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = closeCd,
                                tint = headerTint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                if (!shaded) {
                    ThemedHorizontalDivider()
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("floater_body_$panelId"),
                    ) {
                        content()
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .linkpointFocusable(shape = MaterialTheme.shapes.small)
                                .semantics {
                                    contentDescription = resizeCd
                                    customActions = resizeCustomActions
                                }
                                .onKeyEvent { event ->
                                    handleFloaterKeyEvent(
                                        event = event,
                                        rect = currentRect,
                                        viewport = currentViewport,
                                        canClose = canClose,
                                        resizeOnly = true,
                                        onRectChange = currentOnRectChange,
                                        onClose = currentOnClose,
                                    )
                                }
                                .pointerInput(panelId) {
                                    detectDragGestures(
                                        onDragStart = {
                                            currentOnFocus()
                                            resizeAccumW = 0f
                                            resizeAccumH = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            resizeAccumW += with(density) { dragAmount.x.toDp().value }
                                            resizeAccumH += with(density) { dragAmount.y.toDp().value }
                                            val dw = resizeAccumW.roundToInt()
                                            val dh = resizeAccumH.roundToInt()
                                            if (dw != 0 || dh != 0) {
                                                resizeAccumW -= dw
                                                resizeAccumH -= dh
                                                val next = currentRect.copy(
                                                    widthDp = currentRect.widthDp + dw,
                                                    heightDp = currentRect.heightDp + dh,
                                                )
                                                currentOnRectChange(
                                                    LayoutPackStateController.enforceFloaterRect(next, currentViewport),
                                                )
                                            }
                                        },
                                    )
                                }
                                .testTag("floater_resize_$panelId"),
                            contentAlignment = Alignment.BottomEnd,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DragHandle,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(4.dp)
                                    .size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
