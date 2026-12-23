package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.linkpointDpadCapture

internal const val FLOATER_KEY_STEP_DP: Float = 10f
internal const val FLOATER_KEY_FINE_STEP_DP: Float = 1f
internal const val FLOATER_MIN_WIDTH_DP: Float = 216f
internal const val FLOATER_MIN_HEIGHT_DP: Float = 96f

/**
 * Desktop workspace coordinate bounds above the bottom taskbar, matching
 * `linkpoint-design/docs/react/src/hooks/useAppState.js:L1660-L1828`.
 */
@Immutable
internal data class DesktopWorkspaceBounds(
    val widthDp: Float = 1280f,
    val heightDp: Float = 800f,
    val taskbarHeightDp: Float = DESKTOP_TASKBAR_HEIGHT.value,
) {
    val safeWidthDp: Float
        get() = widthDp.takeIf { it.isFinite() }?.coerceAtLeast(FLOATER_MIN_WIDTH_DP) ?: FLOATER_MIN_WIDTH_DP

    val availableHeightDp: Float
        get() {
            val safeHeight = heightDp.takeIf { it.isFinite() } ?: FLOATER_MIN_HEIGHT_DP
            val safeTaskbar = taskbarHeightDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
            return (safeHeight - safeTaskbar).coerceAtLeast(FLOATER_MIN_HEIGHT_DP)
        }
}

/**
 * Immutable geometry, z-order, and body-mode snapshot for a single desktop floater frame.
 */
@Immutable
internal data class DesktopFloaterFrameState(
    val id: String,
    val xDp: Float,
    val yDp: Float,
    val widthDp: Float,
    val heightDp: Float,
    val zIndex: Int,
    val isPreviewBody: Boolean = false,
)

/**
 * Distinguishes whether keyboard arrows move the focused floater frame or resize it via its
 * focused resize handle.
 */
internal enum class FloaterKeyboardFocusTarget {
    FRAME,
    RESIZE_HANDLE,
}

/**
 * Keyboard window controller for desktop floaters, matching
 * `linkpoint-design/docs/react/src/components/FloaterWindow.jsx:L36-L69,L380-L407` and
 * `useAppState.js:L1606-L1681,L1798-L1828`:
 * - Focusing a floater frame or resize handle raises its `zIndex` to the front.
 * - Swapping a focused floater from preview content to active body schedules focus restoration
 *   on the floater frame.
 * - Arrow keys move/resize by 10dp; Shift+Arrow keys move/resize by 1dp.
 * - Coordinates and dimensions are clamped to [DesktopWorkspaceBounds] above the taskbar with
 *   a minimum floater size of 216dp by 96dp.
 * - Key events are ignored while text input is focused or any modal dialog/sheet is open.
 */
internal class FloaterKeyboardController(
    initialBounds: DesktopWorkspaceBounds = DesktopWorkspaceBounds(),
) {
    private val framesMap = mutableStateMapOf<String, DesktopFloaterFrameState>()
    private var nextZIndex by mutableIntStateOf(1)

    var workspaceBounds by mutableStateOf(initialBounds)
        private set

    var focusedFloaterId by mutableStateOf<String?>(null)
        private set

    var focusTarget by mutableStateOf(FloaterKeyboardFocusTarget.FRAME)
        private set

    var capturedFloaterId by mutableStateOf<String?>(null)
        private set

    var pendingFrameFocusRestoreId by mutableStateOf<String?>(null)
        private set

    val frames: Map<String, DesktopFloaterFrameState>
        get() = framesMap

    fun frameFor(id: String): DesktopFloaterFrameState? = framesMap[id]

    fun updateWorkspaceBounds(bounds: DesktopWorkspaceBounds) {
        workspaceBounds = bounds
        for ((id, frame) in framesMap.toMap()) {
            framesMap[id] = clampFrame(frame, bounds)
        }
    }

    fun registerFloater(
        id: String,
        initialXDp: Float = 24f,
        initialYDp: Float = 24f,
        initialWidthDp: Float = 320f,
        initialHeightDp: Float = 240f,
        isPreviewBody: Boolean = false,
    ) {
        val existing = framesMap[id]
        if (existing != null) {
            framesMap[id] = clampFrame(existing.copy(isPreviewBody = isPreviewBody), workspaceBounds)
            return
        }
        val z = nextZIndex++
        framesMap[id] = clampFrame(
            DesktopFloaterFrameState(
                id = id,
                xDp = initialXDp,
                yDp = initialYDp,
                widthDp = initialWidthDp,
                heightDp = initialHeightDp,
                zIndex = z,
                isPreviewBody = isPreviewBody,
            ),
            workspaceBounds,
        )
    }

    fun unregisterFloater(id: String) {
        val _ = framesMap.remove(id)
        if (focusedFloaterId == id) {
            focusedFloaterId = null
            focusTarget = FloaterKeyboardFocusTarget.FRAME
        }
        if (capturedFloaterId == id) {
            capturedFloaterId = null
        }
        if (pendingFrameFocusRestoreId == id) {
            pendingFrameFocusRestoreId = null
        }
    }

    fun focusFloater(
        id: String,
        target: FloaterKeyboardFocusTarget = FloaterKeyboardFocusTarget.FRAME,
    ) {
        val current = framesMap[id] ?: return
        val maxZ = framesMap.values.maxOfOrNull { it.zIndex } ?: 0
        val raisedZ = if (current.zIndex <= maxZ) {
            val next = maxOf(nextZIndex, maxZ + 1)
            nextZIndex = next + 1
            next
        } else {
            current.zIndex
        }
        framesMap[id] = current.copy(zIndex = raisedZ)
        focusedFloaterId = id
        focusTarget = target
    }

    fun clearFocus(id: String? = null) {
        if (id == null || focusedFloaterId == id) {
            focusedFloaterId = null
            focusTarget = FloaterKeyboardFocusTarget.FRAME
        }
        if (id == null || capturedFloaterId == id) {
            capturedFloaterId = null
        }
    }

    fun setCaptureActive(
        id: String,
        target: FloaterKeyboardFocusTarget,
        active: Boolean,
    ) {
        if (active) {
            if (!framesMap.containsKey(id)) return
            focusFloater(id, target)
            capturedFloaterId = id
        } else if (capturedFloaterId == id) {
            capturedFloaterId = null
        }
    }

    /**
     * Records a preview-list to active-body transition for [id]. If the floater is currently
     * focused while transitioning out of preview mode, schedules frame focus restoration.
     */
    fun notifyBodySwapped(id: String, isPreviewBody: Boolean) {
        val current = framesMap[id] ?: return
        val swappedFromPreviewToActive = current.isPreviewBody && !isPreviewBody
        framesMap[id] = current.copy(isPreviewBody = isPreviewBody)
        if (swappedFromPreviewToActive && focusedFloaterId == id) {
            focusTarget = FloaterKeyboardFocusTarget.FRAME
            pendingFrameFocusRestoreId = id
        }
    }

    fun consumeFrameFocusRestore(id: String): Boolean {
        if (pendingFrameFocusRestoreId != id) return false
        pendingFrameFocusRestoreId = null
        return true
    }

    fun moveFloater(id: String, deltaXDp: Float, deltaYDp: Float) {
        val current = framesMap[id] ?: return
        val moved = current.copy(
            xDp = current.xDp + deltaXDp,
            yDp = current.yDp + deltaYDp,
        )
        framesMap[id] = clampFrame(moved, workspaceBounds)
    }

    fun resizeFloater(id: String, deltaWidthDp: Float, deltaHeightDp: Float) {
        val current = framesMap[id] ?: return
        val maxW = (workspaceBounds.safeWidthDp - current.xDp).coerceAtLeast(FLOATER_MIN_WIDTH_DP)
        val maxH = (workspaceBounds.availableHeightDp - current.yDp).coerceAtLeast(FLOATER_MIN_HEIGHT_DP)
        val nextW = (current.widthDp + deltaWidthDp).coerceIn(FLOATER_MIN_WIDTH_DP, maxW)
        val nextH = (current.heightDp + deltaHeightDp).coerceIn(FLOATER_MIN_HEIGHT_DP, maxH)
        framesMap[id] = clampFrame(
            current.copy(widthDp = nextW, heightDp = nextH),
            workspaceBounds,
        )
    }

    /**
     * Handles Arrow (10dp) and Shift+Arrow (1dp) key events for the currently focused desktop
     * floater frame or resize handle. Never intercepts events while [textInputFocused] or
     * [hasOpenModal] is true.
     */
    fun handleKeyEvent(
        key: Key,
        type: KeyEventType,
        isShiftPressed: Boolean,
        textInputFocused: Boolean,
        hasOpenModal: Boolean,
        captureActive: Boolean = capturedFloaterId != null && capturedFloaterId == focusedFloaterId,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        if (textInputFocused || hasOpenModal || !captureActive) return false
        val targetId = focusedFloaterId ?: return false
        if (!framesMap.containsKey(targetId)) return false

        val step = if (isShiftPressed) FLOATER_KEY_FINE_STEP_DP else FLOATER_KEY_STEP_DP
        val (dx, dy) = when (key) {
            Key.DirectionLeft -> -step to 0f
            Key.DirectionRight -> step to 0f
            Key.DirectionUp -> 0f to -step
            Key.DirectionDown -> 0f to step
            else -> return false
        }
        when (focusTarget) {
            FloaterKeyboardFocusTarget.FRAME -> moveFloater(targetId, dx, dy)
            FloaterKeyboardFocusTarget.RESIZE_HANDLE -> resizeFloater(targetId, dx, dy)
        }
        return true
    }

    private fun clampFrame(
        frame: DesktopFloaterFrameState,
        bounds: DesktopWorkspaceBounds,
    ): DesktopFloaterFrameState {
        val width = frame.widthDp.coerceIn(FLOATER_MIN_WIDTH_DP, bounds.safeWidthDp)
        val height = frame.heightDp.coerceIn(FLOATER_MIN_HEIGHT_DP, bounds.availableHeightDp)
        val maxX = (bounds.safeWidthDp - width).coerceAtLeast(0f)
        val maxY = (bounds.availableHeightDp - height).coerceAtLeast(0f)
        val x = frame.xDp.coerceIn(0f, maxX)
        val y = frame.yDp.coerceIn(0f, maxY)
        return frame.copy(xDp = x, yDp = y, widthDp = width, heightDp = height)
    }
}

internal val LocalFloaterKeyboardController = compositionLocalOf<FloaterKeyboardController?> { null }

/**
 * Focusable desktop floater frame wired to [FloaterKeyboardController].
 * Focusing the frame raises its z-order and enables Arrow (10dp) / Shift+Arrow (1dp) movement;
 * focusing the resize handle enables Arrow / Shift+Arrow resizing clamped to desktop workspace
 * bounds above the taskbar with minimum size 216dp x 96dp. Swapping from [isPreviewBody] = true
 * to false preserves focus on the floater frame.
 */
@Composable
internal fun DesktopFloaterFrame(
    id: String,
    title: String,
    controller: FloaterKeyboardController,
    modifier: Modifier = Modifier,
    initialXDp: Float = 24f,
    initialYDp: Float = 24f,
    initialWidthDp: Float = 320f,
    initialHeightDp: Float = 240f,
    isPreviewBody: Boolean = false,
    textInputFocused: Boolean = false,
    hasOpenModal: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val frameFocusRequester = remember(id) { FocusRequester() }
    val resizeHandleFocusRequester = remember(id) { FocusRequester() }

    DisposableEffect(controller, id) {
        controller.registerFloater(
            id = id,
            initialXDp = initialXDp,
            initialYDp = initialYDp,
            initialWidthDp = initialWidthDp,
            initialHeightDp = initialHeightDp,
            isPreviewBody = isPreviewBody,
        )
        onDispose {
            controller.unregisterFloater(id)
        }
    }

    LaunchedEffect(controller, id, isPreviewBody) {
        controller.notifyBodySwapped(id = id, isPreviewBody = isPreviewBody)
        if (controller.consumeFrameFocusRestore(id)) {
            frameFocusRequester.requestFocus()
        }
    }

    val frame = controller.frameFor(id) ?: DesktopFloaterFrameState(
        id = id,
        xDp = initialXDp,
        yDp = initialYDp,
        widthDp = initialWidthDp,
        heightDp = initialHeightDp,
        zIndex = 1,
        isPreviewBody = isPreviewBody,
    )
    val isFocused = controller.focusedFloaterId == id
    val shape = layout.cameraHudPanelShape()
    val resizeCd = stringResource(R.string.desktop_floater_resize_handle_cd)

    Surface(
        modifier = modifier
            .zIndex(frame.zIndex.toFloat())
            .offset(x = frame.xDp.dp, y = frame.yDp.dp)
            .size(width = frame.widthDp.dp, height = frame.heightDp.dp)
            .focusRequester(frameFocusRequester)
            .onFocusChanged { focusState ->
                if (focusState.isFocused) {
                    controller.focusFloater(id, FloaterKeyboardFocusTarget.FRAME)
                } else if (focusState.hasFocus) {
                    if (controller.focusedFloaterId != id) {
                        controller.focusFloater(id, FloaterKeyboardFocusTarget.FRAME)
                    }
                }
            }
            .linkpointDpadCapture(
                shape = shape,
                captureEnabled = !textInputFocused && !hasOpenModal,
                onCaptureChanged = { active ->
                    controller.setCaptureActive(id, FloaterKeyboardFocusTarget.FRAME, active)
                },
                onCapturedKeyEvent = { keyEvent ->
                    controller.handleKeyEvent(
                        key = keyEvent.key,
                        type = keyEvent.type,
                        isShiftPressed = keyEvent.isShiftPressed,
                        textInputFocused = textInputFocused,
                        hasOpenModal = hasOpenModal,
                        captureActive = true,
                    )
                },
            )
            .then(
                if (layout.shadowPolicy == ShadowPolicy.BEVEL) {
                    Modifier.bevel3DFrame(raised = true, thickness = 2.dp)
                } else {
                    Modifier
                },
            )
            .accessibleOverlayPane(title)
            .testTag("desktop_floater_frame_$id"),
        shape = shape,
        color = cs.surfaceContainerHigh,
        contentColor = cs.onSurface,
        border = BorderStroke(
            width = if (isFocused) (layout.borderWidth + 1.dp).coerceAtLeast(2.dp) else layout.borderWidth.coerceAtLeast(1.dp),
            color = if (isFocused) cs.primary else cs.outlineVariant,
        ),
        shadowElevation = if (layout.shadowPolicy == ShadowPolicy.ELEVATED) look.cardElevation else 0.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = HUD_MIN_TOUCH_TARGET)
                    .focusRequester(resizeHandleFocusRequester)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            controller.focusFloater(id, FloaterKeyboardFocusTarget.RESIZE_HANDLE)
                        }
                    }
                    .linkpointDpadCapture(
                        shape = MaterialTheme.shapes.small,
                        captureEnabled = !textInputFocused && !hasOpenModal,
                        onCaptureChanged = { active ->
                            controller.setCaptureActive(id, FloaterKeyboardFocusTarget.RESIZE_HANDLE, active)
                        },
                        onCapturedKeyEvent = { keyEvent ->
                            controller.handleKeyEvent(
                                key = keyEvent.key,
                                type = keyEvent.type,
                                isShiftPressed = keyEvent.isShiftPressed,
                                textInputFocused = textInputFocused,
                                hasOpenModal = hasOpenModal,
                                captureActive = true,
                            )
                        },
                    )
                    .padding(6.dp)
                    .semantics { contentDescription = resizeCd }
                    .testTag("desktop_floater_resize_handle_$id"),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Layout.DragHandle,
                    contentDescription = null,
                    tint = if (isFocused && controller.focusTarget == FloaterKeyboardFocusTarget.RESIZE_HANDLE) {
                        cs.primary
                    } else {
                        cs.onSurfaceVariant
                    },
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
