package app.linkpoint.viewer.world

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import kotlin.math.hypot

/**
 * Shared 3D viewport touch controller used by both Filament (`WorldRenderer`) and
 * OpenGL ES (`GlesWorldRenderer`) renderers.
 *
 * - Delegates pointer-ID-scoped tap/drag/pinch discrimination to [ViewportTapDetector] so
 *   two-thumb play works in either touch order without Compose joystick touches triggering
 *   pinch-zoom or dropping viewport drags.
 * - Routes viewport pinch-zoom through [CameraRig.zoom] so `MIN_DISTANCE..MAX_DISTANCE` (64f),
 *   RLVa camera limits, and Mouselook transitions stay consistent across renderers.
 * - Preserves `HUD_SCALE_MIN..HUD_SCALE_MAX` pinch scaling and HUD panning while
 *   `hudEditLayoutMode` is active.
 * - Preserves `WorldSurfaceView` accessibility tap handling (`TouchExploration`,
 *   `recordTapPosition`, and `performClick`).
 */
class ViewportTouchController(
    private val cameraRig: CameraRig,
    touchSlopPx: Float = ViewportTapDetector.DEFAULT_TOUCH_SLOP_PX,
    tapMaxDurationMs: Long = ViewportTapDetector.DEFAULT_TAP_MAX_DURATION_MS,
    doubleTapTimeoutMs: Long = ViewportTapDetector.DEFAULT_DOUBLE_TAP_TIMEOUT_MS,
    doubleTapSlopPx: Float = ViewportTapDetector.DEFAULT_DOUBLE_TAP_SLOP_PX,
    private val isHudEditActive: () -> Boolean = { false },
    private val onHudPinch: (pinchRatio: Float) -> Unit = {},
    private val onHudPan: (panDx: Float, panDy: Float, viewHeight: Int) -> Unit = { _, _, _ -> },
    private val onHudGrabDown: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val onHudGrabMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudGrabUp: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudGrabCancel: () -> Unit = {},
    private val onGizmoGrabDown: (view: View, x: Float, y: Float, toolType: Int) -> Boolean = { _, _, _, _ -> false },
    private val onGizmoGrabMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onGizmoGrabUp: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onGizmoGrabCancel: () -> Unit = {},
    private val isHapticsEnabled: () -> Boolean = { true },
    private val isDoubleTapEnabled: () -> Boolean = { false },
    private val onFallbackTap: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onFallbackDoubleTap: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onStylusPrimaryButton: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val postDelayedAction: (view: View, delayMs: Long, action: Runnable) -> Unit = { view, delayMs, action ->
        val _ = view.postDelayed(action, delayMs)
    },
    private val cancelDelayedAction: (view: View, action: Runnable) -> Unit = { view, action ->
        val _ = view.removeCallbacks(action)
    },
    private val onSecondaryClick: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onAltPrimaryFocusDown: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val isCameraPassthroughActive: () -> Boolean = { false },
    private val onPassthroughDrag: (panDx: Float, panDy: Float, viewHeight: Int) -> Unit = { _, _, _ -> },
    private val onPassthroughPinch: (pinchRatio: Float) -> Unit = {},
    private val onPassthroughRecenterTap: () -> Unit = {},
    private val onPassthroughTap: (x: Float, y: Float) -> Unit = { _, _ -> onPassthroughRecenterTap() },
    private val shouldConsumePrimaryMouseClickForRecapture: (view: View) -> Boolean = { view ->
        (view as? WorldSurfaceView)?.shouldConsumePrimaryMouseClickForRecapture?.invoke() == true
    },
    private val onPrimaryMouseRecapture: (view: View) -> Unit = {},
    private val hudLoupeLongPressMs: Long = DEFAULT_HUD_LOUPE_LONG_PRESS_MS,
    private val isHudLoupeModeEnabled: () -> Boolean = { false },
    private val canStartHudLoupeAt: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val onHudLoupeStart: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val onHudLoupeMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudLoupeCommit: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudLoupeCancel: () -> Unit = {},
) : View.OnTouchListener {
    private enum class ActiveMouseGesture(val isAltPrimary: Boolean = false) {
        NONE,
        SECONDARY_CLICK,
        TERTIARY_PAN,
        ALT_PRIMARY_ZOOM_ORBIT(isAltPrimary = true),
        CTRL_ALT_PRIMARY_ORBIT(isAltPrimary = true),
        CTRL_ALT_SHIFT_PRIMARY_PAN(isAltPrimary = true),
        POINTER_RECAPTURE_CLICK,
    }

    private val touchSlopPx: Float = touchSlopPx.coerceAtLeast(1f)
    private val tapDetector =
        ViewportTapDetector(
            touchSlopPx = touchSlopPx,
            tapMaxDurationMs = tapMaxDurationMs,
            doubleTapTimeoutMs = doubleTapTimeoutMs,
            doubleTapSlopPx = doubleTapSlopPx,
        )

    private var lastDownTimeMs = 0L
    private var mouselookExitAccumMeters = 0f
    private var twoFingerPanAccumX = 0f
    private var twoFingerPanAccumY = 0f
    private var twoFingerPanEngaged = false
    private var hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
    private var hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
    private var pendingHudLoupePointerId = MotionEvent.INVALID_POINTER_ID
    private var pendingHudLoupeView: View? = null
    private var pendingHudLoupeRunnable: Runnable? = null
    private var pendingHudLoupeDownX = 0f
    private var pendingHudLoupeDownY = 0f
    private var pendingHudLoupeLastX = 0f
    private var pendingHudLoupeLastY = 0f
    private var gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
    private var stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
    private var pendingSingleTapView: View? = null
    private var pendingSingleTapRunnable: Runnable? = null
    private var activeMouseGesture = ActiveMouseGesture.NONE
    private var mousePointerId = MotionEvent.INVALID_POINTER_ID
    private var mouseDownX = 0f
    private var mouseDownY = 0f
    private var mouseLastX = 0f
    private var mouseLastY = 0f
    private var mouseMovedBeyondSlop = false

    /** True while an active drag, pinch, HUD grab, HUD loupe, gizmo grab, stylus side-button press, or mouse-button drag is in progress. */
    val isPointerGestureActive: Boolean
        get() = hudGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
            hudLoupePointerId != MotionEvent.INVALID_POINTER_ID ||
            pendingHudLoupePointerId != MotionEvent.INVALID_POINTER_ID ||
            gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
            stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID ||
            activeMouseGesture != ActiveMouseGesture.NONE ||
            tapDetector.ownedPointerCount > 0

    override fun onTouch(
        v: View,
        e: MotionEvent,
    ): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = e.actionIndex
                val pointerId = e.getPointerId(idx)
                val x = e.getX(idx)
                val y = e.getY(idx)
                val toolType = e.getToolType(idx)
                val buttonState = e.buttonState
                if (isStylusPrimaryButtonEvent(toolType, buttonState) ||
                    !dispatchMouseDown(v, pointerId, x, y, buttonState, e.metaState)
                ) {
                    dispatchDown(
                        v = v,
                        pointerId = pointerId,
                        x = x,
                        y = y,
                        eventTimeMs = e.eventTime,
                        toolType = toolType,
                        buttonState = buttonState,
                    )
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (activeMouseGesture != ActiveMouseGesture.NONE) return true
                val idx = e.actionIndex
                dispatchPointerDown(v, e.getPointerId(idx), e.getX(idx), e.getY(idx), e.eventTime) {
                    syncOwnedPointerCoords(e)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeMouseGesture != ActiveMouseGesture.NONE) {
                    val idx = e.findPointerIndex(mousePointerId)
                    if (idx >= 0) {
                        dispatchMouseMove(e.getX(idx), e.getY(idx), e.metaState)
                    }
                    return true
                }
                dispatchMove(v, viewHeight = v.height.coerceAtLeast(1)) { pid ->
                    val idx = e.findPointerIndex(pid)
                    if (idx >= 0) e.getX(idx) to e.getY(idx) else null
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (activeMouseGesture != ActiveMouseGesture.NONE) return true
                val idx = e.actionIndex
                dispatchPointerUp(
                    v = v,
                    pointerId = e.getPointerId(idx),
                    x = e.getX(idx),
                    y = e.getY(idx),
                    eventTimeMs = e.eventTime,
                    syncOwned = { syncOwnedPointerCoords(e) },
                ) {
                    v.performClick()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                dispatchCancel()
            }

            MotionEvent.ACTION_UP -> {
                val idx = e.actionIndex
                val pointerId = e.getPointerId(idx)
                val x = e.getX(idx)
                val y = e.getY(idx)
                if (activeMouseGesture != ActiveMouseGesture.NONE) {
                    dispatchMouseUp(v, pointerId, x, y)
                    return true
                }
                dispatchUp(v, pointerId, x, y, e.eventTime) {
                    v.performClick()
                }
            }
        }
        return true
    }

    /**
     * Pure JVM-testable mouse button gesture starter. Returns `true` if a desktop mouse-button
     * gesture (`BUTTON_SECONDARY`, `BUTTON_TERTIARY`, `Alt` / `Ctrl+Alt` / `Ctrl+Alt+Shift` +
     * `BUTTON_PRIMARY`, or a primary mouse click consumed for mouselook pointer recapture)
     * claimed the press.
     */
    fun dispatchMouseDown(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        buttonState: Int,
        metaState: Int,
    ): Boolean {
        val gesture = resolveMouseGesture(buttonState, metaState)
            ?: if (isPlainPrimaryMouseClick(buttonState, metaState) && shouldConsumePrimaryMouseClickForRecapture(v)) {
                ActiveMouseGesture.POINTER_RECAPTURE_CLICK
            } else {
                return false
            }
        cancelPendingSingleTap()
        tapDetector.clearDoubleTapHistory()
        activeMouseGesture = gesture
        mousePointerId = pointerId
        mouseDownX = x
        mouseDownY = y
        mouseLastX = x
        mouseLastY = y
        mouseMovedBeyondSlop = false
        (v as? WorldSurfaceView)?.onViewportTouchDown?.invoke()
        when (gesture) {
            ActiveMouseGesture.ALT_PRIMARY_ZOOM_ORBIT,
            ActiveMouseGesture.CTRL_ALT_PRIMARY_ORBIT,
            -> {
                if (!onAltPrimaryFocusDown(v, x, y) && cameraRig.mode != CameraMode.FOCUS) {
                    cameraRig.enterCameraOnlyOrbit()
                }
            }

            ActiveMouseGesture.POINTER_RECAPTURE_CLICK -> {
                onPrimaryMouseRecapture(v)
            }

            ActiveMouseGesture.NONE,
            ActiveMouseGesture.SECONDARY_CLICK,
            ActiveMouseGesture.TERTIARY_PAN,
            ActiveMouseGesture.CTRL_ALT_SHIFT_PRIMARY_PAN,
            -> Unit
        }
        return true
    }

    /** Pure JVM-testable mouse button drag handler for active desktop mouse gestures. */
    fun dispatchMouseMove(
        x: Float,
        y: Float,
        metaState: Int? = null,
    ) {
        var gesture = activeMouseGesture
        if (gesture == ActiveMouseGesture.NONE) return
        if (metaState != null && gesture.isAltPrimary && (metaState and KeyEvent.META_ALT_ON) != 0) {
            gesture = resolveAltPrimaryGesture(metaState)
            activeMouseGesture = gesture
        }
        val dx = x - mouseLastX
        val dy = y - mouseLastY
        mouseLastX = x
        mouseLastY = y
        if (!mouseMovedBeyondSlop && hypot((x - mouseDownX).toDouble(), (y - mouseDownY).toDouble()).toFloat() > touchSlopPx) {
            mouseMovedBeyondSlop = true
        }
        when (gesture) {
            ActiveMouseGesture.SECONDARY_CLICK -> Unit

            ActiveMouseGesture.TERTIARY_PAN,
            ActiveMouseGesture.CTRL_ALT_SHIFT_PRIMARY_PAN,
            -> {
                cameraRig.handleTwoFingerPan(dx, dy)
            }

            ActiveMouseGesture.ALT_PRIMARY_ZOOM_ORBIT -> {
                if (cameraRig.mode != CameraMode.FOCUS && !cameraRig.isMouselookForced()) {
                    cameraRig.enterCameraOnlyOrbit()
                }
                if (dx != 0f) {
                    cameraRig.handleTouchDrag(dx, 0f)
                }
                if (dy != 0f) {
                    val dollyScale = cameraRig.distance.coerceAtLeast(CameraRig.MIN_DISTANCE) * ALT_DOLLY_ZOOM_SCALE_PER_PX
                    cameraRig.zoom(dy * dollyScale)
                }
            }

            ActiveMouseGesture.CTRL_ALT_PRIMARY_ORBIT -> {
                if (cameraRig.mode != CameraMode.FOCUS && !cameraRig.isMouselookForced()) {
                    cameraRig.enterCameraOnlyOrbit()
                }
                cameraRig.handleTouchDrag(dx, dy)
            }

            ActiveMouseGesture.POINTER_RECAPTURE_CLICK, ActiveMouseGesture.NONE -> Unit
        }
    }

    /** Pure JVM-testable mouse button release handler for active desktop mouse gestures. */
    fun dispatchMouseUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
    ) {
        val gesture = activeMouseGesture
        val movedBeyondSlop = mouseMovedBeyondSlop ||
            hypot((x - mouseDownX).toDouble(), (y - mouseDownY).toDouble()).toFloat() > touchSlopPx
        val matchesPointer = mousePointerId == pointerId || mousePointerId == MotionEvent.INVALID_POINTER_ID
        resetMouseGestureState()
        if (gesture == ActiveMouseGesture.SECONDARY_CLICK && matchesPointer && !movedBeyondSlop) {
            onSecondaryClick(v, x, y)
        }
    }

    private fun resolveMouseGesture(buttonState: Int, metaState: Int): ActiveMouseGesture? = when {
        (buttonState and MotionEvent.BUTTON_SECONDARY) != 0 -> ActiveMouseGesture.SECONDARY_CLICK

        (buttonState and MotionEvent.BUTTON_TERTIARY) != 0 -> ActiveMouseGesture.TERTIARY_PAN

        (buttonState and MotionEvent.BUTTON_PRIMARY) != 0 && (metaState and KeyEvent.META_ALT_ON) != 0 ->
            resolveAltPrimaryGesture(metaState)

        else -> null
    }

    private fun resolveAltPrimaryGesture(metaState: Int): ActiveMouseGesture {
        val ctrlPressed = (metaState and KeyEvent.META_CTRL_ON) != 0
        val shiftPressed = (metaState and KeyEvent.META_SHIFT_ON) != 0
        return when {
            ctrlPressed && shiftPressed -> ActiveMouseGesture.CTRL_ALT_SHIFT_PRIMARY_PAN
            ctrlPressed -> ActiveMouseGesture.CTRL_ALT_PRIMARY_ORBIT
            else -> ActiveMouseGesture.ALT_PRIMARY_ZOOM_ORBIT
        }
    }

    private fun isPlainPrimaryMouseClick(buttonState: Int, metaState: Int): Boolean = (buttonState and MotionEvent.BUTTON_PRIMARY) != 0 &&
        (metaState and KeyEvent.META_ALT_ON) == 0

    private fun resetMouseGestureState() {
        activeMouseGesture = ActiveMouseGesture.NONE
        mousePointerId = MotionEvent.INVALID_POINTER_ID
        mouseDownX = 0f
        mouseDownY = 0f
        mouseLastX = 0f
        mouseLastY = 0f
        mouseMovedBeyondSlop = false
    }

    fun dispatchDown(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
        buttonState: Int = 0,
    ) {
        cancelPendingSingleTap()
        val worldSv = v as? WorldSurfaceView
        if (isStylusPrimaryButtonEvent(toolType, buttonState)) {
            handleCancel()
            tapDetector.clearDoubleTapHistory()
            hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
            if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onGizmoGrabCancel()
            }
            stylusPrimaryButtonPointerId = pointerId
            worldSv?.onViewportTouchDown?.invoke()
            val _ = onStylusPrimaryButton(v, x, y)
            return
        }
        stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
        cancelPendingHudLoupe()
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
            onHudLoupeCancel()
        }
        if (canStartHudLoupeAt(v, x, y)) {
            if (isHudLoupeModeEnabled() && onHudLoupeStart(v, x, y)) {
                tapDetector.clearDoubleTapHistory()
                hudLoupePointerId = pointerId
                hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                worldSv?.onViewportTouchDown?.invoke()
                WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
                return
            }
            if (!isHudLoupeModeEnabled() && hudLoupeLongPressMs > 0L) {
                tapDetector.clearDoubleTapHistory()
                pendingHudLoupePointerId = pointerId
                pendingHudLoupeView = v
                pendingHudLoupeDownX = x
                pendingHudLoupeDownY = y
                pendingHudLoupeLastX = x
                pendingHudLoupeLastY = y
                val runnable = Runnable {
                    if (pendingHudLoupePointerId != pointerId) return@Runnable
                    val targetView = pendingHudLoupeView ?: return@Runnable
                    val lx = pendingHudLoupeLastX
                    val ly = pendingHudLoupeLastY
                    pendingHudLoupePointerId = MotionEvent.INVALID_POINTER_ID
                    pendingHudLoupeView = null
                    pendingHudLoupeRunnable = null
                    if (onHudLoupeStart(targetView, lx, ly)) {
                        hudLoupePointerId = pointerId
                        WorldHostBridge.performHaptic(targetView, WorldHapticCue.GESTURE_START, isHapticsEnabled())
                    } else if (onHudGrabDown(targetView, pendingHudLoupeDownX, pendingHudLoupeDownY)) {
                        hudGrabPointerId = pointerId
                    }
                }
                pendingHudLoupeRunnable = runnable
                postDelayedAction(v, hudLoupeLongPressMs, runnable)
                hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                worldSv?.onViewportTouchDown?.invoke()
                return
            }
        }
        if (onHudGrabDown(v, x, y)) {
            tapDetector.clearDoubleTapHistory()
            hudGrabPointerId = pointerId
            gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
            worldSv?.onViewportTouchDown?.invoke()
            return
        }
        hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
        if (onGizmoGrabDown(v, x, y, toolType)) {
            tapDetector.clearDoubleTapHistory()
            gizmoGrabPointerId = pointerId
            worldSv?.onViewportTouchDown?.invoke()
            return
        }
        gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
        val ownedCount = handlePointerDown(pointerId, x, y, eventTimeMs)
        if (ownedCount == 1) {
            worldSv?.onViewportTouchDown?.invoke()
        }
    }

    internal fun dispatchPointerDown(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        syncOwned: () -> Unit = {},
    ) {
        if (stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID) return
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) return
        if (pendingHudLoupePointerId != MotionEvent.INVALID_POINTER_ID) return
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) return
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) return
        cancelPendingSingleTap()
        val worldSv = v as? WorldSurfaceView
        if (onHudGrabDown(v, x, y)) {
            handleCancel()
            hudGrabPointerId = pointerId
            worldSv?.onViewportTouchDown?.invoke()
            return
        }
        syncOwned()
        val ownedCount = handlePointerDown(pointerId, x, y, eventTimeMs)
        if (ownedCount == 1) {
            worldSv?.onViewportTouchDown?.invoke()
        } else if (ownedCount == 2) {
            WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
        }
    }

    internal fun dispatchMove(
        v: View,
        viewHeight: Int = v.height.coerceAtLeast(1),
        lookup: (pointerId: Int) -> Pair<Float, Float>?,
    ) {
        if (stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID) return
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            val coords = lookup(hudLoupePointerId)
            if (coords != null) {
                onHudLoupeMove(v, coords.first, coords.second)
            } else {
                hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
                onHudLoupeCancel()
            }
            return
        }
        if (pendingHudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            val pendingId = pendingHudLoupePointerId
            val coords = lookup(pendingId)
            if (coords == null) {
                cancelPendingHudLoupe()
                return
            }
            pendingHudLoupeLastX = coords.first
            pendingHudLoupeLastY = coords.second
            val dist = hypot(
                (coords.first - pendingHudLoupeDownX).toDouble(),
                (coords.second - pendingHudLoupeDownY).toDouble(),
            ).toFloat()
            if (dist > touchSlopPx) {
                val downX = pendingHudLoupeDownX
                val downY = pendingHudLoupeDownY
                cancelPendingHudLoupe()
                if (onHudGrabDown(v, downX, downY)) {
                    hudGrabPointerId = pendingId
                    onHudGrabMove(v, coords.first, coords.second)
                }
            }
            return
        }
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val coords = lookup(hudGrabPointerId)
            if (coords != null) {
                onHudGrabMove(v, coords.first, coords.second)
            } else {
                hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onHudGrabCancel()
            }
            return
        }
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val coords = lookup(gizmoGrabPointerId)
            if (coords != null) {
                onGizmoGrabMove(v, coords.first, coords.second)
            } else {
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onGizmoGrabCancel()
            }
            return
        }
        val _ = handlePointersMove(viewHeight = viewHeight.coerceAtLeast(1), lookup = lookup)
    }

    internal fun dispatchPointerUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        syncOwned: () -> Unit = {},
        invokePerformClick: () -> Unit = { v.performClick() },
    ) {
        if (stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == stylusPrimaryButtonPointerId) {
                stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
            }
            return
        }
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == hudLoupePointerId) {
                hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
                onHudLoupeCommit(v, x, y)
            }
            return
        }
        if (pendingHudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == pendingHudLoupePointerId) {
                val downX = pendingHudLoupeDownX
                val downY = pendingHudLoupeDownY
                cancelPendingHudLoupe()
                if (onHudGrabDown(v, downX, downY)) {
                    onHudGrabUp(v, x, y)
                }
            }
            return
        }
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == hudGrabPointerId) {
                hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onHudGrabUp(v, x, y)
            }
            return
        }
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == gizmoGrabPointerId) {
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onGizmoGrabUp(v, x, y)
            }
            return
        }
        syncOwned()
        val _ = finishPointerUp(v, pointerId, x, y, eventTimeMs, invokePerformClick)
    }

    internal fun dispatchCancel() {
        stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
        resetMouseGestureState()
        cancelPendingHudLoupe()
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
            onHudLoupeCancel()
        }
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
            onHudGrabCancel()
        }
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
            onGizmoGrabCancel()
        }
        handleCancel()
    }

    internal fun dispatchUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        invokePerformClick: () -> Unit = { v.performClick() },
    ) {
        if (stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID) {
            stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
            handleCancel()
            return
        }
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            val isLoupePointer = pointerId == hudLoupePointerId
            hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
            if (isLoupePointer) {
                onHudLoupeCommit(v, x, y)
            } else {
                onHudLoupeCancel()
            }
            handleCancel()
            return
        }
        if (pendingHudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            val isPendingPointer = pointerId == pendingHudLoupePointerId
            val downX = pendingHudLoupeDownX
            val downY = pendingHudLoupeDownY
            cancelPendingHudLoupe()
            if (isPendingPointer && onHudGrabDown(v, downX, downY)) {
                onHudGrabUp(v, x, y)
            }
            handleCancel()
            return
        }
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val isGrabPointer = pointerId == hudGrabPointerId
            hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
            if (isGrabPointer) {
                onHudGrabUp(v, x, y)
            } else {
                onHudGrabCancel()
            }
            handleCancel()
            return
        }
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val isGrabPointer = pointerId == gizmoGrabPointerId
            gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
            if (isGrabPointer) {
                onGizmoGrabUp(v, x, y)
            } else {
                onGizmoGrabCancel()
            }
            handleCancel()
            return
        }
        val _ = finishPointerUp(v, pointerId, x, y, eventTimeMs, invokePerformClick)
    }

    /** Pure JVM-testable entry point for pointer-down events. Returns viewport-owned pointer count. */
    fun handlePointerDown(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
    ): Int {
        val ownedCount = tapDetector.onPointerDown(pointerId, x, y, eventTimeMs)
        if (ownedCount == 1) {
            lastDownTimeMs = eventTimeMs
            mouselookExitAccumMeters = 0f
        }
        resetTwoFingerPanState()
        return ownedCount
    }

    /** Pure JVM-testable entry point for pointer-move events. */
    fun handlePointersMove(
        viewHeight: Int = 1000,
        lookup: (pointerId: Int) -> Pair<Float, Float>?,
    ): ViewportTapDetector.MoveResult {
        val hudEditActive = isHudEditActive()
        val passthroughActive = !hudEditActive && isCameraPassthroughActive()
        val move = tapDetector.onPointersMove(lookup)
        if (move.isPinching) {
            if (hudEditActive) {
                onHudPinch(move.pinchRatio)
            } else if (passthroughActive) {
                onPassthroughPinch(move.pinchRatio)
            } else {
                val startedInMouselook = cameraRig.mode == CameraMode.MOUSELOOK
                applyPinchZoom(move.pinchRatio)
                if (!startedInMouselook && cameraRig.mode != CameraMode.MOUSELOOK) {
                    applyTwoFingerPan(move.panDx, move.panDy)
                } else {
                    resetTwoFingerPanState()
                }
            }
        } else if (move.isDragging && (move.panDx != 0f || move.panDy != 0f)) {
            mouselookExitAccumMeters = 0f
            resetTwoFingerPanState()
            if (hudEditActive) {
                onHudPan(move.panDx, move.panDy, viewHeight.coerceAtLeast(1))
            } else if (passthroughActive) {
                onPassthroughDrag(move.panDx, move.panDy, viewHeight.coerceAtLeast(1))
            } else {
                cameraRig.handleTouchDrag(move.panDx, move.panDy)
            }
        }
        return move
    }

    /** Pure JVM-testable entry point for pointer-up events returning full [ViewportTapDetector.TapOutcome]. */
    internal fun handlePointerUpWithOutcome(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
    ): ViewportTapDetector.TapOutcome {
        val outcome = tapDetector.onPointerUpWithOutcome(pointerId, x, y, eventTimeMs)
        if (tapDetector.ownedPointerCount < 2) {
            mouselookExitAccumMeters = 0f
            resetTwoFingerPanState()
        }
        return outcome
    }

    /** Pure JVM-testable entry point for pointer-up events. Returns true iff a short tap occurred. */
    internal fun handlePointerUp(
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
    ): Boolean = handlePointerUpWithOutcome(pointerId, x, y, eventTimeMs) != ViewportTapDetector.TapOutcome.NONE

    /** Pure JVM-testable entry point for gesture cancellation. */
    fun handleCancel() {
        cancelPendingSingleTap()
        tapDetector.onCancel()
        mouselookExitAccumMeters = 0f
        resetTwoFingerPanState()
    }

    /** Cancel any deferred single-tap confirmation callback (e.g. on view detach, stop, or second tap). */
    internal fun cancelPendingSingleTap() {
        val view = pendingSingleTapView
        val runnable = pendingSingleTapRunnable
        pendingSingleTapView = null
        pendingSingleTapRunnable = null
        if (view != null && runnable != null) {
            cancelDelayedAction(view, runnable)
        }
    }

    internal fun cancelPendingHudLoupe() {
        val view = pendingHudLoupeView
        val runnable = pendingHudLoupeRunnable
        pendingHudLoupePointerId = MotionEvent.INVALID_POINTER_ID
        pendingHudLoupeView = null
        pendingHudLoupeRunnable = null
        if (view != null && runnable != null) {
            cancelDelayedAction(view, runnable)
        }
    }

    /** Refresh an already-owned pointer's coordinates prior to secondary down/up handoff. */
    internal fun updateOwnedPointer(
        pointerId: Int,
        x: Float,
        y: Float,
    ) {
        tapDetector.updateOwnedPointer(pointerId, x, y)
    }

    private fun applyPinchZoom(pinchRatio: Float) {
        val safeRatio = pinchRatio.coerceAtLeast(MIN_PINCH_RATIO)
        val deltaMeters = pinchRatioToDeltaMeters(cameraRig.distance, safeRatio)
        if (cameraRig.mode == CameraMode.MOUSELOOK) {
            if (deltaMeters > 0f) {
                mouselookExitAccumMeters += deltaMeters
                if (mouselookExitAccumMeters > MOUSELOOK_EXIT_THRESHOLD_METERS) {
                    val exitDelta = mouselookExitAccumMeters
                    mouselookExitAccumMeters = 0f
                    cameraRig.zoom(exitDelta)
                }
            } else {
                mouselookExitAccumMeters = 0f
            }
        } else {
            mouselookExitAccumMeters = 0f
            cameraRig.zoom(deltaMeters)
        }
    }

    private fun applyTwoFingerPan(
        panDx: Float,
        panDy: Float,
    ) {
        if (panDx == 0f && panDy == 0f) return
        if (!twoFingerPanEngaged) {
            twoFingerPanAccumX += panDx
            twoFingerPanAccumY += panDy
            val distSq = twoFingerPanAccumX * twoFingerPanAccumX + twoFingerPanAccumY * twoFingerPanAccumY
            if (distSq <= TWO_FINGER_PAN_DEADZONE_PX * TWO_FINGER_PAN_DEADZONE_PX) {
                return
            }
            twoFingerPanEngaged = true
        }
        cameraRig.handleTwoFingerPan(panDx, panDy)
    }

    private fun resetTwoFingerPanState() {
        twoFingerPanAccumX = 0f
        twoFingerPanAccumY = 0f
        twoFingerPanEngaged = false
    }

    private fun syncOwnedPointerCoords(e: MotionEvent) {
        for (pid in tapDetector.ownedPointerIds()) {
            val idx = e.findPointerIndex(pid)
            if (idx >= 0) {
                tapDetector.updateOwnedPointer(pid, e.getX(idx), e.getY(idx))
            }
        }
    }

    /**
     * Complete a pointer-up event against [v], invoking [View.performClick] (via [invokePerformClick])
     * iff [tapDetector] recognizes a single-finger tap.
     *
     * When [isDoubleTapEnabled] is true (and neither TalkBack touch exploration nor HUD layout
     * edit mode is active), single-tap confirmation is deferred by [ViewportTapDetector.doubleTapTimeoutMs]
     * so a second tap within the window triggers double-tap without firing single-tap `performClick`.
     */
    fun finishPointerUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        invokePerformClick: () -> Unit = { v.performClick() },
    ): Boolean {
        val worldSv = v as? WorldSurfaceView
        val touchExploration = worldSv?.isTouchExplorationEnabled() == true
        val upTimeMs = if (touchExploration) lastDownTimeMs else eventTimeMs
        val passthroughActive = !isHudEditActive() && isCameraPassthroughActive()
        val doubleTapActive = isDoubleTapEnabled() && !touchExploration && !isHudEditActive() && !passthroughActive
        if (!doubleTapActive) {
            cancelPendingSingleTap()
            tapDetector.clearDoubleTapHistory()
            if (!handlePointerUp(pointerId, x, y, upTimeMs)) {
                return false
            }
            if (passthroughActive) {
                WorldHostBridge.performHaptic(v, WorldHapticCue.CHIP_TAP, isHapticsEnabled())
                onPassthroughTap(x, y)
                return true
            }
            worldSv?.recordTapPosition(x, y)
            invokePerformClick()
            if (worldSv == null) {
                onFallbackTap(v, x, y)
            }
            return true
        }

        return when (handlePointerUpWithOutcome(pointerId, x, y, upTimeMs)) {
            ViewportTapDetector.TapOutcome.NONE -> false

            ViewportTapDetector.TapOutcome.DOUBLE_TAP -> {
                cancelPendingSingleTap()
                if (worldSv != null) {
                    val _ = worldSv.dispatchSurfaceDoubleTap(x, y)
                } else {
                    onFallbackDoubleTap(v, x, y)
                }
                true
            }

            ViewportTapDetector.TapOutcome.SINGLE_TAP -> {
                cancelPendingSingleTap()
                val runnable = Runnable {
                    pendingSingleTapView = null
                    pendingSingleTapRunnable = null
                    worldSv?.recordTapPosition(x, y)
                    invokePerformClick()
                    if (worldSv == null) {
                        onFallbackTap(v, x, y)
                    }
                }
                pendingSingleTapView = v
                pendingSingleTapRunnable = runnable
                postDelayedAction(v, tapDetector.doubleTapTimeoutMs, runnable)
                true
            }
        }
    }

    companion object {
        private const val MIN_PINCH_RATIO = 0.05f
        private const val MOUSELOOK_EXIT_THRESHOLD_METERS = 0.2f
        private const val ALT_DOLLY_ZOOM_SCALE_PER_PX = 0.004f
        internal const val TWO_FINGER_PAN_DEADZONE_PX = 12f
        const val DEFAULT_HUD_LOUPE_LONG_PRESS_MS = 320L

        /**
         * Returns true when a stylus or eraser pointer has its primary side button pressed
         * (`BUTTON_STYLUS_PRIMARY`), which opens the object context menu instead of orbiting.
         */
        internal fun isStylusPrimaryButtonEvent(
            toolType: Int,
            buttonState: Int,
        ): Boolean = StylusHoverTracker.isStylusToolType(toolType) &&
            (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

        /**
         * Convert a multiplicative [pinchRatio] (`curSpread / lastSpread`) into an additive
         * delta in meters for [CameraRig.zoom]. Spreading fingers (`pinchRatio > 1f`) yields a
         * negative delta (zoom in); pinching together (`pinchRatio < 1f`) yields a positive delta.
         */
        fun pinchRatioToDeltaMeters(
            currentDistance: Float,
            pinchRatio: Float,
        ): Float {
            val safeRatio = pinchRatio.coerceAtLeast(MIN_PINCH_RATIO)
            val baseDistance = currentDistance.coerceAtLeast(CameraRig.MIN_DISTANCE)
            return baseDistance * (1f / safeRatio - 1f)
        }
    }
}
