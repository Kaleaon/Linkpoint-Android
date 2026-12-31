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
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedInteractiveStateOverlay
import app.linkpoint.viewer.ui.components.themedPointerHoverIcon
import kotlin.math.roundToInt
import kotlin.math.sqrt
import android.view.PointerIcon as AndroidPointerIcon

val FLOATER_RESIZE_EDGE_THICKNESS = 8.dp
val FLOATER_RESIZE_OUTER_OUTSET = 4.dp
val FLOATER_RESIZE_TOP_INNER_LIP = 2.dp
val FLOATER_RESIZE_TOP_THICKNESS = FLOATER_RESIZE_OUTER_OUTSET + FLOATER_RESIZE_TOP_INNER_LIP
val FLOATER_RESIZE_CORNER_SIZE = 16.dp
val FLOATER_RESIZE_GRIP_ICON_SIZE = 12.dp
private val FLOATER_RESIZE_CORNER_INSET_THRESHOLD = 10.dp

/**
 * Computes the diagonal inset needed to keep the bottom-end resize grip icon inside a rounded
 * floater corner of [bottomCornerRadius], returning `0.dp` for standard packs (`<= 10.dp`).
 */
fun floaterResizeGripCornerInset(bottomCornerRadius: Dp): Dp = if (bottomCornerRadius > FLOATER_RESIZE_CORNER_INSET_THRESHOLD) {
    (bottomCornerRadius.value * (1f - 1f / sqrt(2f))).dp
} else {
    0.dp
}

/**
 * Computes the primary bottom-end resize corner box size so it accommodates the outset,
 * radius-aware grip inset, and 12dp grip icon without shrinking below [FLOATER_RESIZE_CORNER_SIZE].
 */
fun floaterPrimaryResizeCornerSize(bottomCornerRadius: Dp): Dp = maxOf(
    FLOATER_RESIZE_CORNER_SIZE,
    FLOATER_RESIZE_OUTER_OUTSET + floaterResizeGripCornerInset(bottomCornerRadius) + FLOATER_RESIZE_GRIP_ICON_SIZE,
)

/**
 * Returns true when an initial pointer press should trigger floater drag, double-click shade,
 * or perimeter resize gestures. Mouse input requires the primary button with no secondary or
 * tertiary buttons held; touch and stylus pointers (which report zero button flags on Android)
 * are allowed unless secondary or tertiary buttons are pressed.
 */
fun isPrimaryOrTouchPointerPress(
    down: PointerInputChange,
    buttons: PointerButtons,
): Boolean = when (down.type) {
    PointerType.Mouse -> buttons.isPrimaryPressed && !buttons.isSecondaryPressed && !buttons.isTertiaryPressed
    else -> !buttons.isSecondaryPressed && !buttons.isTertiaryPressed
}

/**
 * Perimeter edge or corner resize zone for a desktop floating window.
 */
enum class FloaterResizeEdge(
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
fun translateFloaterRect(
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
fun resizeFloaterRect(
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
fun BoxScope.FloaterPerimeterResizeLayer(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    canMinimise: Boolean = false,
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
    onMinimise: () -> Unit = {},
    showPrimaryGripIcon: Boolean = true,
) {
    val edgeThickness = FLOATER_RESIZE_EDGE_THICKNESS
    val topThickness = FLOATER_RESIZE_TOP_THICKNESS
    val cornerSize = FLOATER_RESIZE_CORNER_SIZE
    val primaryCornerSize = floaterPrimaryResizeCornerSize(chrome.bottomCornerRadius)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl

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
            .padding(start = cornerSize, end = primaryCornerSize)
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
            .align(AbsoluteAlignment.CenterLeft)
            .fillMaxHeight()
            .padding(top = cornerSize, bottom = if (isRtl) primaryCornerSize else cornerSize)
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
            .align(AbsoluteAlignment.CenterRight)
            .fillMaxHeight()
            .padding(top = cornerSize, bottom = if (isRtl) cornerSize else primaryCornerSize)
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
            .align(AbsoluteAlignment.TopLeft)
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
            .align(AbsoluteAlignment.TopLeft)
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
            .align(AbsoluteAlignment.TopRight)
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
            .align(AbsoluteAlignment.TopRight)
            .padding(top = topThickness)
            .width(edgeThickness)
            .height(cornerSize - topThickness),
    )
    val secondaryBottomEdge = if (isRtl) FloaterResizeEdge.BOTTOM_RIGHT else FloaterResizeEdge.BOTTOM_LEFT
    val secondaryBottomAlignment = if (isRtl) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft
    FloaterResizeHandle(
        panelId = panelId,
        edge = secondaryBottomEdge,
        chrome = chrome,
        canClose = canClose,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == secondaryBottomEdge,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) secondaryBottomEdge else null)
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
        showGripIcon = false,
        modifier = Modifier
            .align(secondaryBottomAlignment)
            .size(cornerSize),
    )
    FloaterPrimaryResizeHandle(
        panelId = panelId,
        chrome = chrome,
        canClose = canClose,
        canMinimise = canMinimise,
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
        onMinimise = onMinimise,
        showPrimaryGripIcon = showPrimaryGripIcon,
    )
}

@Composable
fun BoxScope.FloaterPrimaryResizeHandle(
    panelId: String,
    chrome: ResolvedFloaterChrome,
    canClose: Boolean,
    canMinimise: Boolean = false,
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
    onMinimise: () -> Unit = {},
    showPrimaryGripIcon: Boolean = true,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val primaryEdge = if (isRtl) FloaterResizeEdge.BOTTOM_LEFT else FloaterResizeEdge.BOTTOM_RIGHT
    val primaryAlignment = if (isRtl) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight
    val primaryCornerSize = floaterPrimaryResizeCornerSize(chrome.bottomCornerRadius)
    FloaterResizeHandle(
        panelId = panelId,
        edge = primaryEdge,
        chrome = chrome,
        canClose = canClose,
        canMinimise = canMinimise,
        resizeCd = resizeCd,
        resizeCustomActions = resizeCustomActions,
        isResizing = activeResizeEdge == primaryEdge,
        onResizingChange = { resizing ->
            onActiveResizeEdgeChange(if (resizing) primaryEdge else null)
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
        onMinimise = onMinimise,
        modifier = Modifier
            .align(primaryAlignment)
            .size(primaryCornerSize),
        showGripIcon = showPrimaryGripIcon,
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
    canMinimise: Boolean = false,
    onMinimise: () -> Unit = {},
    attachTestTag: Boolean = true,
    pointerInputKeySuffix: String = "body",
    showGripIcon: Boolean = false,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val stateTokens = rememberThemedControlStateTokens()
    val interactionSource = remember(panelId, edge, pointerInputKeySuffix) { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPrimaryHandle = edge == if (isRtl) FloaterResizeEdge.BOTTOM_LEFT else FloaterResizeEdge.BOTTOM_RIGHT
    val isSharpBevel = LookResolver.isSharpBevel(layout) || chrome.isBevelFrame
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel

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
                drawBorder = shouldDrawFloaterInteractiveDragBorder(
                    isSharpBevel = isSharpBevel,
                    isRoundedBevel = isRoundedBevel,
                ),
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
                                    canMinimise = canMinimise,
                                    resizeOnly = true,
                                    isCaptured = true,
                                    shaded = currentShaded(),
                                    headerHeightDp = currentHeaderHeightDp(),
                                    onRectChange = onRectChange,
                                    onClose = onClose,
                                    onMinimise = onMinimise,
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
                    latestOnFocus()
                    down.consume()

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
                                change.consume()
                                break
                            }
                            val delta = change.position - change.previousPosition
                            if (!dragging) {
                                totalDragPx += delta.getDistance()
                                if (totalDragPx >= slopPx) {
                                    dragging = true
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
        if (showGripIcon) {
            val gripPadding = FLOATER_RESIZE_OUTER_OUTSET + floaterResizeGripCornerInset(chrome.bottomCornerRadius)
            Icon(
                imageVector = LinkpointIcons.Layout.DragHandle,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(end = gripPadding, bottom = gripPadding)
                    .size(FLOATER_RESIZE_GRIP_ICON_SIZE)
                    .testTag("floater_resize_grip_$panelId")
                    .graphicsLayer { scaleX = if (isRtl) -1f else 1f },
            )
        }
    }
}
