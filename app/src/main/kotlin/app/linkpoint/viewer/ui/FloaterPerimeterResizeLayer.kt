package app.linkpoint.viewer.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedInteractiveStateOverlay
import app.linkpoint.viewer.ui.components.themedPointerHoverIcon
import kotlin.math.roundToInt
import kotlin.math.sqrt
import android.view.PointerIcon as AndroidPointerIcon

internal val FLOATER_RESIZE_EDGE_THICKNESS = 8.dp
internal val FLOATER_RESIZE_OUTER_OUTSET = 4.dp
internal val FLOATER_RESIZE_TOP_INNER_LIP = 2.dp
internal val FLOATER_RESIZE_TOP_THICKNESS = FLOATER_RESIZE_OUTER_OUTSET + FLOATER_RESIZE_TOP_INNER_LIP
internal val FLOATER_RESIZE_CORNER_SIZE = 16.dp
internal val FLOATER_RESIZE_GRIP_ICON_SIZE = 12.dp
internal val FLOATER_RESIZE_CORNER_INSET_THRESHOLD = 10.dp

/**
 * Computes the extra inset needed to keep the bottom-right resize grip inside the quarter-circle
 * arc of high-radius rounded floaters (`bottomCornerRadius > 10.dp`), while keeping `0.dp` extra
 * inset for standard (`<= 10.dp`) and sharp packs.
 */
internal fun floaterResizeCornerInset(bottomCornerRadius: Dp): Dp {
    if (bottomCornerRadius <= FLOATER_RESIZE_CORNER_INSET_THRESHOLD) return 0.dp
    return bottomCornerRadius * (1f - 1f / sqrt(2f))
}

/**
 * Computes the bottom-right corner handle size so the hit target expands to contain the inset
 * `12.dp` grip icon while preserving at least [FLOATER_RESIZE_CORNER_SIZE] (`16.dp`).
 */
internal fun floaterBottomRightCornerSize(bottomCornerRadius: Dp): Dp {
    val cornerInset = floaterResizeCornerInset(bottomCornerRadius)
    return maxOf(
        FLOATER_RESIZE_CORNER_SIZE,
        FLOATER_RESIZE_OUTER_OUTSET + cornerInset + FLOATER_RESIZE_GRIP_ICON_SIZE,
    )
}

/**
 * Returns true when an initial pointer press should trigger floater drag, double-click shade,
 * or perimeter resize gestures. Mouse input requires the primary button with no secondary or
 * tertiary buttons held; touch and stylus pointers (which report zero button flags on Android)
 * are allowed unless secondary or tertiary buttons are pressed.
 */
internal fun isPrimaryOrTouchPointerPress(
    down: PointerInputChange,
    buttons: PointerButtons,
): Boolean = when (down.type) {
    PointerType.Mouse -> buttons.isPrimaryPressed && !buttons.isSecondaryPressed && !buttons.isTertiaryPressed
    else -> !buttons.isSecondaryPressed && !buttons.isTertiaryPressed
}

/**
 * Perimeter edge or corner resize zone for a desktop floating window.
 */
internal enum class FloaterResizeEdge(
    val left: Boolean = false,
    val top: Boolean = false,
    val right: Boolean = false,
    val bottom: Boolean = false,
    val testTagPrefix: String,
    val pointerIconType: Int,
) {
    LEFT(
        left = true,
        testTagPrefix = "floater_resize_left_",
        pointerIconType = AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW,
    ),
    RIGHT(
        right = true,
        testTagPrefix = "floater_resize_right_",
        pointerIconType = AndroidPointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW,
    ),
    TOP(
        top = true,
        testTagPrefix = "floater_resize_top_",
        pointerIconType = AndroidPointerIcon.TYPE_VERTICAL_DOUBLE_ARROW,
    ),
    BOTTOM(
        bottom = true,
        testTagPrefix = "floater_resize_bottom_",
        pointerIconType = AndroidPointerIcon.TYPE_VERTICAL_DOUBLE_ARROW,
    ),
    TOP_LEFT(
        left = true,
        top = true,
        testTagPrefix = "floater_resize_top_left_",
        pointerIconType = AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
    ),
    TOP_RIGHT(
        right = true,
        top = true,
        testTagPrefix = "floater_resize_top_right_",
        pointerIconType = AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
    ),
    BOTTOM_LEFT(
        left = true,
        bottom = true,
        testTagPrefix = "floater_resize_bottom_left_",
        pointerIconType = AndroidPointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW,
    ),
    BOTTOM_RIGHT(
        right = true,
        bottom = true,
        testTagPrefix = "floater_resize_",
        pointerIconType = AndroidPointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW,
    ),
}

/**
 * Pure translation step for titlebar dragging, clamping the resulting rectangle inside [viewport].
 */
internal fun translateFloaterRect(
    rect: LpRect,
    dxDp: Int,
    dyDp: Int,
    viewport: LpViewport,
    shaded: Boolean = false,
    headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
): LpRect = LayoutPackStateController.enforceFloaterRect(
    rect = rect.copy(
        xDp = rect.xDp + dxDp,
        yDp = rect.yDp + dyDp,
    ),
    viewport = viewport,
    shaded = shaded,
    headerHeightDp = headerHeightDp,
)

/**
 * Pure edge/corner resize step for desktop floating windows.
 *
 * Anchors the opposite edge on west (`left`) and north (`top`) resizes so shrinking to
 * [LayoutPackStateController.MIN_FLOATER_WIDTH_DP] or [LayoutPackStateController.MIN_FLOATER_HEIGHT_DP]
 * (or expanding to the viewport boundary) never drifts the right or bottom edge.
 */
internal fun resizeFloaterRect(
    rect: LpRect,
    edge: FloaterResizeEdge,
    dxDp: Int,
    dyDp: Int,
    viewport: LpViewport,
): LpRect {
    val minW = LayoutPackStateController.MIN_FLOATER_WIDTH_DP.coerceAtMost(viewport.width)
    val minH = LayoutPackStateController.MIN_FLOATER_HEIGHT_DP.coerceAtMost(viewport.height)
    val rightEdge = rect.xDp + rect.widthDp
    val bottomEdge = rect.yDp + rect.heightDp

    val (newX, newWidth) = when {
        edge.left -> {
            val maxX = (rightEdge - minW).coerceAtLeast(0)
            val clampedX = (rect.xDp + dxDp).coerceIn(0, maxX)
            clampedX to (rightEdge - clampedX)
        }

        edge.right -> {
            val maxW = (viewport.width - rect.xDp).coerceAtLeast(minW)
            rect.xDp to (rect.widthDp + dxDp).coerceIn(minW, maxW)
        }

        else -> rect.xDp to rect.widthDp
    }

    val (newY, newHeight) = when {
        edge.top -> {
            val maxY = (bottomEdge - minH).coerceAtLeast(0)
            val clampedY = (rect.yDp + dyDp).coerceIn(0, maxY)
            clampedY to (bottomEdge - clampedY)
        }

        edge.bottom -> {
            val maxH = (viewport.height - rect.yDp).coerceAtLeast(minH)
            rect.yDp to (rect.heightDp + dyDp).coerceIn(minH, maxH)
        }

        else -> rect.yDp to rect.heightDp
    }

    return LayoutPackStateController.enforceFloaterRect(
        rect = LpRect(
            xDp = newX,
            yDp = newY,
            widthDp = newWidth,
            heightDp = newHeight,
        ),
        viewport = viewport,
    )
}

@Composable
internal fun BoxScope.FloaterPerimeterResizeLayer(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    resizeCd: String,
    resizeCustomActions: List<CustomAccessibilityAction>,
    activeResizeEdge: FloaterResizeEdge?,
    onActiveResizeEdgeChange: (FloaterResizeEdge?) -> Unit,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentHeaderHeightDp: () -> Int,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onTransientRectChange: (LpRect) -> Unit,
    onRectCommit: () -> Unit,
    onClose: () -> Unit,
) {
    val edgeThickness = FLOATER_RESIZE_EDGE_THICKNESS
    val topThickness = FLOATER_RESIZE_TOP_THICKNESS
    val cornerSize = FLOATER_RESIZE_CORNER_SIZE
    val bottomRightCornerSize = floaterBottomRightCornerSize(chrome.bottomCornerRadius)

    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .padding(horizontal = cornerSize)
            .height(topThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(start = cornerSize, end = bottomRightCornerSize)
            .height(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .padding(vertical = cornerSize)
            .width(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(top = cornerSize, bottom = bottomRightCornerSize)
            .width(edgeThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopStart)
            .width(cornerSize)
            .height(topThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        attachTestTag = false,
        pointerInputKeySuffix = "side_arm",
        modifier = Modifier
            .align(Alignment.TopStart)
            .padding(top = topThickness)
            .width(edgeThickness)
            .height(cornerSize - topThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .width(cornerSize)
            .height(topThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.TOP_RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.TOP_RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.TOP_RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        attachTestTag = false,
        pointerInputKeySuffix = "side_arm",
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(top = topThickness)
            .width(edgeThickness)
            .height(cornerSize - topThickness),
    )
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM_LEFT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM_LEFT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM_LEFT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .size(cornerSize),
    )
    FloaterPrimaryResizeHandle(
        panelId = panelId,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        activeResizeEdge = activeResizeEdge,
        onActiveResizeEdgeChange = onActiveResizeEdgeChange,
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
    )
}

@Composable
internal fun BoxScope.FloaterPrimaryResizeHandle(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    resizeCd: String,
    resizeCustomActions: List<CustomAccessibilityAction>,
    activeResizeEdge: FloaterResizeEdge?,
    onActiveResizeEdgeChange: (FloaterResizeEdge?) -> Unit,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentHeaderHeightDp: () -> Int,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onTransientRectChange: (LpRect) -> Unit,
    onRectCommit: () -> Unit,
    onClose: () -> Unit,
) {
    FloaterResizeHandle(
        panelId = panelId,
        edge = FloaterResizeEdge.BOTTOM_RIGHT,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == FloaterResizeEdge.BOTTOM_RIGHT,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) FloaterResizeEdge.BOTTOM_RIGHT else null)
        },
        currentRect = currentRect,
        currentViewport = currentViewport,
        currentShaded = currentShaded,
        currentHeaderHeightDp = currentHeaderHeightDp,
        onFocus = onFocus,
        onRectChange = onRectChange,
        onTransientRectChange = onTransientRectChange,
        onRectCommit = onRectCommit,
        onClose = onClose,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .size(floaterBottomRightCornerSize(chrome.bottomCornerRadius)),
    )
}

@Composable
private fun FloaterResizeHandle(
    panelId: String,
    edge: FloaterResizeEdge,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    resizeCd: String,
    resizeCustomActions: List<CustomAccessibilityAction>,
    isResizing: Boolean,
    onResizingChange: (Boolean) -> Unit,
    currentRect: () -> LpRect,
    currentViewport: () -> LpViewport,
    currentShaded: () -> Boolean,
    currentHeaderHeightDp: () -> Int,
    onFocus: () -> Unit,
    onRectChange: (LpRect) -> Unit,
    onTransientRectChange: (LpRect) -> Unit,
    onRectCommit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    attachTestTag: Boolean = true,
    pointerInputKeySuffix: String = "body",
) {
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember(panelId, edge, pointerInputKeySuffix) { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPrimaryHandle = edge == FloaterResizeEdge.BOTTOM_RIGHT

    val latestCurrentRect by rememberUpdatedState(currentRect)
    val latestCurrentViewport by rememberUpdatedState(currentViewport)
    val latestOnFocus by rememberUpdatedState(onFocus)
    val latestOnTransientRectChange by rememberUpdatedState(onTransientRectChange)
    val latestOnRectCommit by rememberUpdatedState(onRectCommit)
    val latestOnResizingChange by rememberUpdatedState(onResizingChange)

    Box(
        modifier = modifier
            .hoverable(interactionSource = interactionSource, enabled = true)
            .themedPointerHoverIcon(enabled = true, icon = PointerIcon(edge.pointerIconType))
            .themedInteractiveStateOverlay(
                tokens = stateTokens,
                shape = if (isPrimaryHandle) chrome.actionButtonShape else RectangleShape,
                enabled = true,
                hovered = isHovered,
                dragged = isResizing,
                borderWidth = look.controlBorderWidth,
            )
            .then(
                if (isPrimaryHandle) {
                    Modifier
                        .systemGestureExclusion()
                        .linkpointDpadCapture(
                            shape = chrome.actionButtonShape,
                            onCapturedKeyEvent = { event ->
                                handleFloaterKeyEvent(
                                    event = event,
                                    rect = latestCurrentRect(),
                                    viewport = latestCurrentViewport(),
                                    canClose = canClose,
                                    resizeOnly = true,
                                    isCaptured = true,
                                    shaded = currentShaded(),
                                    headerHeightDp = currentHeaderHeightDp(),
                                    onRectChange = onRectChange,
                                    onClose = onClose,
                                )
                            },
                        )
                        .semantics {
                            contentDescription = resizeCd
                            customActions = resizeCustomActions
                        }
                } else {
                    Modifier
                },
            )
            .pointerInput(panelId, edge, pointerInputKeySuffix) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    if (!isPrimaryOrTouchPointerPress(down, currentEvent.buttons)) {
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { change ->
                                if (!change.isConsumed) change.consume()
                            }
                            if (event.changes.none { it.pressed }) break
                        }
                        return@awaitEachGesture
                    }

                    var emittedResizeUpdate = false
                    var resizeAccumX = 0f
                    var resizeAccumY = 0f
                    var runningRect = latestCurrentRect()
                    var dragging = false
                    var totalDragPx = 0f
                    val slopPx = viewConfiguration.touchSlop
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (dragging) {
                                    change.consume()
                                }
                                break
                            }
                            val delta = change.position - change.previousPosition
                            if (!dragging) {
                                totalDragPx += delta.getDistance()
                                if (totalDragPx >= slopPx) {
                                    dragging = true
                                    latestOnFocus()
                                    latestOnResizingChange(true)
                                    resizeAccumX = 0f
                                    resizeAccumY = 0f
                                    runningRect = latestCurrentRect()
                                    emittedResizeUpdate = false
                                }
                            }
                            if (dragging && (delta.x != 0f || delta.y != 0f)) {
                                change.consume()
                                resizeAccumX += with(density) { delta.x.toDp().value }
                                resizeAccumY += with(density) { delta.y.toDp().value }
                                val dx = resizeAccumX.roundToInt()
                                val dy = resizeAccumY.roundToInt()
                                if (dx != 0 || dy != 0) {
                                    resizeAccumX -= dx
                                    resizeAccumY -= dy
                                    val clamped = resizeFloaterRect(
                                        rect = runningRect,
                                        edge = edge,
                                        dxDp = dx,
                                        dyDp = dy,
                                        viewport = latestCurrentViewport(),
                                    )
                                    runningRect = clamped
                                    latestOnTransientRectChange(clamped)
                                    emittedResizeUpdate = true
                                }
                            }
                        }
                    } finally {
                        if (dragging) {
                            latestOnResizingChange(false)
                        }
                        if (emittedResizeUpdate) {
                            latestOnRectCommit()
                        }
                    }
                }
            }
            .then(
                if (attachTestTag) {
                    Modifier.testTag("${edge.testTagPrefix}$panelId")
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.BottomEnd,
    ) {
        if (isPrimaryHandle) {
            val gripInset = FLOATER_RESIZE_OUTER_OUTSET + floaterResizeCornerInset(chrome.bottomCornerRadius)
            Icon(
                imageVector = LinkpointIcons.Layout.DragHandle,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(end = gripInset, bottom = gripInset)
                    .size(FLOATER_RESIZE_GRIP_ICON_SIZE)
                    .testTag("floater_resize_grip_$panelId"),
            )
        }
    }
}
