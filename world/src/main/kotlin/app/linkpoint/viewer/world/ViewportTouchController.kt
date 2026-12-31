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
    private val onGizmoPressureUpdate: (pressure: Float, toolType: Int) -> Unit = { _, _ -> },
    private val canHandoffGizmoToTwoFingerCamera: () -> Boolean = { false },
    worldGrabHoldTimeoutMs: Long = DEFAULT_WORLD_GRAB_HOLD_TIMEOUT_MS,
    private val onWorldGrabHold: ((view: View, x: Float, y: Float) -> Boolean)? = null,
    private val onWorldGrabMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onWorldGrabUp: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onWorldGrabCancel: () -> Unit = {},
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
    private val isHudLoupeModeEnabled: () -> Boolean = { false },
    private val canStartHudLoupeAt: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val onHudLoupeStart: (view: View, x: Float, y: Float) -> Boolean = { _, _, _ -> false },
    private val onHudLoupeMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudLoupeCommit: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onHudLoupeCancel: () -> Unit = {},
    private val isBoxSelectModeEnabled: () -> Boolean = { false },
    private val onMarqueeStart: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onMarqueeMove: (view: View, x: Float, y: Float) -> Unit = { _, _, _ -> },
    private val onMarqueeCommit: (view: View, startX: Float, startY: Float, endX: Float, endY: Float) -> Unit = { _, _, _, _, _ -> },
    private val onMarqueeCancel: () -> Unit = {},
    private val isTouchExplorationEnabled: (view: View) -> Boolean = { view ->
        (view as? WorldSurfaceView)?.isTouchExplorationEnabled() == true
    },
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
    private val worldGrabHoldTimeoutMs: Long = worldGrabHoldTimeoutMs.coerceAtLeast(1L)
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
    private var marqueePointerId = MotionEvent.INVALID_POINTER_ID
    private var marqueeStartX = 0f
    private var marqueeStartY = 0f
    private var marqueeLastX = 0f
    private var marqueeLastY = 0f
    private var marqueeDownTimeMs = 0L
    private var marqueeDragEngaged = false
    private var gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
    private var gizmoGrabLastX = 0f
    private var gizmoGrabLastY = 0f
    private var gizmoGrabDownTimeMs = 0L
    private var worldGrabPointerId = MotionEvent.INVALID_POINTER_ID
    private var pendingWorldGrabPointerId = MotionEvent.INVALID_POINTER_ID
    private var pendingWorldGrabView: View? = null
    private var pendingWorldGrabRunnable: Runnable? = null
    private var pendingWorldGrabDownX = 0f
    private var pendingWorldGrabDownY = 0f
    private var pendingWorldGrabLastX = 0f
    private var pendingWorldGrabLastY = 0f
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
    private var touchInputSuppressed = false

    /** True while external viewport touch suppression (such as 2D HUD edit mode) is active. */
    val isTouchInputSuppressed: Boolean
        get() = touchInputSuppressed

    /**
     * Suppress or re-enable viewport touch handling. Enabling suppression immediately cancels
     * any in-flight gesture and ignores subsequent [MotionEvent] sequences until cleared.
     */
    fun setTouchInputSuppressed(suppressed: Boolean) {
        if (touchInputSuppressed == suppressed) return
        touchInputSuppressed = suppressed
        if (suppressed) {
            dispatchCancel()
        }
    }

    /** True while an active drag, pinch, HUD grab, HUD loupe, gizmo grab, in-world touch grab, stylus side-button press, or mouse-button drag is in progress. */
    val isPointerGestureActive: Boolean
        get() = hudGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
            hudLoupePointerId != MotionEvent.INVALID_POINTER_ID ||
            marqueePointerId != MotionEvent.INVALID_POINTER_ID ||
            gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
            worldGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
            stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID ||
            activeMouseGesture != ActiveMouseGesture.NONE ||
            tapDetector.ownedPointerCount > 0

    override fun onTouch(
        v: View,
        e: MotionEvent,
    ): Boolean {
        if (touchInputSuppressed) {
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val idx = e.actionIndex
                val toolType = e.getToolType(idx)
                onGizmoPressureUpdate(e.getPressure(idx), toolType)
                dispatchActionDown(
                    v = v,
                    pointerId = e.getPointerId(idx),
                    x = e.getX(idx),
                    y = e.getY(idx),
                    eventTimeMs = e.eventTime,
                    toolType = toolType,
                    buttonState = e.buttonState,
                    metaState = e.metaState,
                )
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
                if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
                    val idx = e.findPointerIndex(gizmoGrabPointerId)
                    if (idx >= 0) {
                        onGizmoPressureUpdate(e.getPressure(idx), e.getToolType(idx))
                    }
                }
                dispatchMove(v, viewHeight = v.height.coerceAtLeast(1)) { pid ->
                    val idx = e.findPointerIndex(pid)
                    if (idx >= 0) e.getX(idx) to e.getY(idx) else null
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val idx = e.actionIndex
                val pointerId = e.getPointerId(idx)
                val x = e.getX(idx)
                val y = e.getY(idx)
                if (dispatchMousePointerUp(v, pointerId, x, y)) return true
                dispatchPointerUp(
                    v = v,
                    pointerId = pointerId,
                    x = x,
                    y = y,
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
     * Pure JVM-testable `ACTION_DOWN` entry point combining desktop mouse-button routing,
     * viewport mode guards, and touch/primary-click fallback via [dispatchDown].
     */
    fun dispatchActionDown(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
        buttonState: Int = 0,
        metaState: Int = 0,
    ) {
        if (touchInputSuppressed) return
        if (!isStylusPrimaryButtonEvent(toolType, buttonState)) {
            if (dispatchMouseDown(v, pointerId, x, y, buttonState, metaState)) {
                return
            }
            if (isMouseGestureBlockedByMode() && resolveMouseGesture(buttonState, metaState) != null) {
                return
            }
        }
        dispatchDown(
            v = v,
            pointerId = pointerId,
            x = x,
            y = y,
            eventTimeMs = eventTimeMs,
            toolType = toolType,
            buttonState = buttonState,
        )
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
        if (touchInputSuppressed || isMouseGestureBlockedByMode()) return false
        val gesture = resolveMouseGesture(buttonState, metaState)
            ?: if (isPlainPrimaryMouseClick(buttonState, metaState) && shouldConsumePrimaryMouseClickForRecapture(v)) {
                ActiveMouseGesture.POINTER_RECAPTURE_CLICK
            } else {
                return false
            }
        cancelPendingSingleTap()
        cancelPendingWorldGrab()
        cancelActiveWorldGrab()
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
        if (touchInputSuppressed) return
        if (isMouseGestureBlockedByMode()) {
            resetMouseGestureState()
            return
        }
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

    /**
     * Pure JVM-testable mouse pointer-up handler for `ACTION_POINTER_UP` events. Returns `true`
     * when an active desktop mouse gesture consumed the pointer lift, completing it via
     * [dispatchMouseUp] only when [pointerId] matches [mousePointerId] so concurrent touch lifts
     * do not cancel the active mouse gesture.
     */
    fun dispatchMousePointerUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
    ): Boolean {
        if (touchInputSuppressed || activeMouseGesture == ActiveMouseGesture.NONE) return false
        if (isMouseGestureBlockedByMode()) {
            resetMouseGestureState()
            return true
        }
        if (pointerId == mousePointerId) {
            dispatchMouseUp(v, pointerId, x, y)
        }
        return true
    }

    /** Pure JVM-testable mouse button release handler for active desktop mouse gestures. */
    fun dispatchMouseUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
    ) {
        if (touchInputSuppressed) return
        if (isMouseGestureBlockedByMode()) {
            resetMouseGestureState()
            return
        }
        val gesture = activeMouseGesture
        val movedBeyondSlop = mouseMovedBeyondSlop ||
            hypot((x - mouseDownX).toDouble(), (y - mouseDownY).toDouble()).toFloat() > touchSlopPx
        val matchesPointer = mousePointerId == pointerId || mousePointerId == MotionEvent.INVALID_POINTER_ID
        resetMouseGestureState()
        if (gesture == ActiveMouseGesture.SECONDARY_CLICK && matchesPointer && !movedBeyondSlop) {
            onSecondaryClick(v, x, y)
        }
    }

    private fun isMouseGestureBlockedByMode(): Boolean = isHudEditActive() || isCameraPassthroughActive() || isHudLoupeModeEnabled()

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
        if (touchInputSuppressed) return
        cancelPendingSingleTap()
        cancelPendingWorldGrab()
        cancelActiveWorldGrab()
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
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) {
            hudLoupePointerId = MotionEvent.INVALID_POINTER_ID
            onHudLoupeCancel()
        }
        if (isHudLoupeModeEnabled() && canStartHudLoupeAt(v, x, y) && onHudLoupeStart(v, x, y)) {
            tapDetector.clearDoubleTapHistory()
            hudLoupePointerId = pointerId
            hudGrabPointerId = MotionEvent.INVALID_POINTER_ID
            gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
            worldSv?.onViewportTouchDown?.invoke()
            WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
            return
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
            gizmoGrabLastX = x
            gizmoGrabLastY = y
            gizmoGrabDownTimeMs = eventTimeMs
            worldSv?.onViewportTouchDown?.invoke()
            return
        }
        gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            val wasEngaged = marqueeDragEngaged
            resetMarqueeState()
            if (wasEngaged) onMarqueeCancel()
        }
        if (isBoxSelectModeEnabled() && !isHudEditActive() && !isCameraPassthroughActive()) {
            tapDetector.clearDoubleTapHistory()
            marqueePointerId = pointerId
            marqueeStartX = x
            marqueeStartY = y
            marqueeLastX = x
            marqueeLastY = y
            marqueeDownTimeMs = eventTimeMs
            marqueeDragEngaged = false
            worldSv?.onViewportTouchDown?.invoke()
            return
        }
        val ownedCount = handlePointerDown(pointerId, x, y, eventTimeMs)
        if (ownedCount == 1) {
            worldSv?.onViewportTouchDown?.invoke()
            if (shouldSchedulePendingWorldGrab(v)) {
                schedulePendingWorldGrab(v, pointerId, x, y)
            }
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
        if (touchInputSuppressed) return
        if (stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID) return
        if (hudLoupePointerId != MotionEvent.INVALID_POINTER_ID) return
        if (hudGrabPointerId != MotionEvent.INVALID_POINTER_ID) return
        if (gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (!canHandoffGizmoToTwoFingerCamera()) return
            val priorPointerId = gizmoGrabPointerId
            val priorX = gizmoGrabLastX
            val priorY = gizmoGrabLastY
            val priorTime = gizmoGrabDownTimeMs
            gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
            onGizmoGrabCancel()
            val _ = handlePointerDown(priorPointerId, priorX, priorY, priorTime)
            syncOwned()
            val ownedCount = handlePointerDown(pointerId, x, y, eventTimeMs)
            if (ownedCount == 2) {
                WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
            }
            return
        }
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            val priorPointerId = marqueePointerId
            val priorX = marqueeLastX
            val priorY = marqueeLastY
            val priorTime = marqueeDownTimeMs
            val wasEngaged = marqueeDragEngaged
            resetMarqueeState()
            if (wasEngaged) onMarqueeCancel()
            val _ = handlePointerDown(priorPointerId, priorX, priorY, priorTime)
            syncOwned()
            val ownedCount = handlePointerDown(pointerId, x, y, eventTimeMs)
            if (ownedCount == 2) {
                WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
            }
            return
        }
        if (worldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            cancelActiveWorldGrab()
            return
        }
        cancelPendingSingleTap()
        cancelPendingWorldGrab()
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
            if (shouldSchedulePendingWorldGrab(v)) {
                schedulePendingWorldGrab(v, pointerId, x, y)
            }
        } else if (ownedCount == 2) {
            WorldHostBridge.performHaptic(v, WorldHapticCue.GESTURE_START, isHapticsEnabled())
        }
    }

    internal fun dispatchMove(
        v: View,
        viewHeight: Int = v.height.coerceAtLeast(1),
        lookup: (pointerId: Int) -> Pair<Float, Float>?,
    ) {
        if (touchInputSuppressed) return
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
                gizmoGrabLastX = coords.first
                gizmoGrabLastY = coords.second
                onGizmoGrabMove(v, coords.first, coords.second)
            } else {
                gizmoGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onGizmoGrabCancel()
            }
            return
        }
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            if (!isBoxSelectModeEnabled()) {
                val wasEngaged = marqueeDragEngaged
                resetMarqueeState()
                if (wasEngaged) onMarqueeCancel()
                return
            }
            val coords = lookup(marqueePointerId)
            if (coords != null) {
                marqueeLastX = coords.first
                marqueeLastY = coords.second
                if (!marqueeDragEngaged) {
                    val dist = hypot((coords.first - marqueeStartX).toDouble(), (coords.second - marqueeStartY).toDouble()).toFloat()
                    if (dist > touchSlopPx) {
                        marqueeDragEngaged = true
                        onMarqueeStart(v, marqueeStartX, marqueeStartY)
                        onMarqueeMove(v, coords.first, coords.second)
                    }
                } else {
                    onMarqueeMove(v, coords.first, coords.second)
                }
            } else {
                val wasEngaged = marqueeDragEngaged
                resetMarqueeState()
                if (wasEngaged) onMarqueeCancel()
            }
            return
        }
        if (worldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val coords = lookup(worldGrabPointerId)
            if (coords != null) {
                onWorldGrabMove(v, coords.first, coords.second)
            } else {
                cancelActiveWorldGrab()
            }
            return
        }
        if (pendingWorldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val coords = lookup(pendingWorldGrabPointerId)
            if (coords == null) {
                cancelPendingWorldGrab()
            } else {
                val dx = coords.first - pendingWorldGrabDownX
                val dy = coords.second - pendingWorldGrabDownY
                if (dx * dx + dy * dy > touchSlopPx * touchSlopPx) {
                    cancelPendingWorldGrab()
                } else {
                    pendingWorldGrabLastX = coords.first
                    pendingWorldGrabLastY = coords.second
                }
            }
        }
        val move = handlePointersMove(viewHeight = viewHeight.coerceAtLeast(1), lookup = lookup)
        if (move.isDragging || move.isPinching) {
            cancelPendingWorldGrab()
        }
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
        if (touchInputSuppressed) return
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
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == marqueePointerId) {
                finishMarqueePointerUp(v, x, y, invokePerformClick)
            }
            return
        }
        if (worldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            if (pointerId == worldGrabPointerId) {
                worldGrabPointerId = MotionEvent.INVALID_POINTER_ID
                onWorldGrabUp(v, x, y)
            }
            return
        }
        if (pointerId == pendingWorldGrabPointerId) {
            cancelPendingWorldGrab()
        }
        syncOwned()
        val _ = finishPointerUp(v, pointerId, x, y, eventTimeMs, invokePerformClick)
    }

    internal fun dispatchCancel() {
        stylusPrimaryButtonPointerId = MotionEvent.INVALID_POINTER_ID
        resetMouseGestureState()
        cancelPendingWorldGrab()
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
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            val wasEngaged = marqueeDragEngaged
            resetMarqueeState()
            if (wasEngaged) onMarqueeCancel()
        }
        cancelActiveWorldGrab()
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
        if (touchInputSuppressed) return
        cancelPendingWorldGrab()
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
        if (marqueePointerId != MotionEvent.INVALID_POINTER_ID) {
            val isMarqueePointer = pointerId == marqueePointerId
            if (isMarqueePointer) {
                finishMarqueePointerUp(v, x, y, invokePerformClick)
            } else {
                val wasEngaged = marqueeDragEngaged
                resetMarqueeState()
                if (wasEngaged) onMarqueeCancel()
            }
            handleCancel()
            return
        }
        if (worldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            val isGrabPointer = pointerId == worldGrabPointerId
            worldGrabPointerId = MotionEvent.INVALID_POINTER_ID
            if (isGrabPointer) {
                onWorldGrabUp(v, x, y)
            } else {
                onWorldGrabCancel()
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
        if (touchInputSuppressed) return 0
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
        if (touchInputSuppressed) {
            return ViewportTapDetector.MoveResult(isDragging = false, isPinching = false)
        }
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

    private fun resetMarqueeState() {
        marqueePointerId = MotionEvent.INVALID_POINTER_ID
        marqueeStartX = 0f
        marqueeStartY = 0f
        marqueeLastX = 0f
        marqueeLastY = 0f
        marqueeDownTimeMs = 0L
        marqueeDragEngaged = false
    }

    private fun finishMarqueePointerUp(
        v: View,
        x: Float,
        y: Float,
        invokePerformClick: () -> Unit,
    ) {
        val startX = marqueeStartX
        val startY = marqueeStartY
        val engaged = marqueeDragEngaged
        resetMarqueeState()
        if (engaged) {
            onMarqueeCommit(v, startX, startY, x, y)
        } else {
            (v as? WorldSurfaceView)?.recordTapPosition(x, y)
            onFallbackTap(v, x, y)
            invokePerformClick()
        }
    }

    /** Pure JVM-testable entry point for gesture cancellation. */
    fun handleCancel() {
        cancelPendingSingleTap()
        cancelPendingWorldGrab()
        tapDetector.onCancel()
        mouselookExitAccumMeters = 0f
        resetTwoFingerPanState()
    }

    private fun shouldSchedulePendingWorldGrab(view: View): Boolean = onWorldGrabHold != null &&
        !isHudEditActive() &&
        !isCameraPassthroughActive() &&
        !isTouchExplorationEnabled(view)

    private fun schedulePendingWorldGrab(
        view: View,
        pointerId: Int,
        x: Float,
        y: Float,
    ) {
        cancelPendingWorldGrab()
        pendingWorldGrabPointerId = pointerId
        pendingWorldGrabView = view
        pendingWorldGrabDownX = x
        pendingWorldGrabDownY = y
        pendingWorldGrabLastX = x
        pendingWorldGrabLastY = y
        lateinit var runnable: Runnable
        runnable = Runnable {
            if (pendingWorldGrabRunnable !== runnable) return@Runnable
            val targetX = pendingWorldGrabLastX
            val targetY = pendingWorldGrabLastY
            pendingWorldGrabPointerId = MotionEvent.INVALID_POINTER_ID
            pendingWorldGrabView = null
            pendingWorldGrabRunnable = null
            if (touchInputSuppressed ||
                tapDetector.ownedPointerCount != 1 ||
                hudGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
                hudLoupePointerId != MotionEvent.INVALID_POINTER_ID ||
                gizmoGrabPointerId != MotionEvent.INVALID_POINTER_ID ||
                stylusPrimaryButtonPointerId != MotionEvent.INVALID_POINTER_ID ||
                activeMouseGesture != ActiveMouseGesture.NONE ||
                !shouldSchedulePendingWorldGrab(view)
            ) {
                return@Runnable
            }
            if (onWorldGrabHold?.invoke(view, targetX, targetY) == true) {
                worldGrabPointerId = pointerId
                cancelPendingSingleTap()
                tapDetector.onCancel()
                tapDetector.clearDoubleTapHistory()
                mouselookExitAccumMeters = 0f
                resetTwoFingerPanState()
            }
        }
        pendingWorldGrabRunnable = runnable
        postDelayedAction(view, worldGrabHoldTimeoutMs, runnable)
    }

    internal fun cancelPendingWorldGrab() {
        val view = pendingWorldGrabView
        val runnable = pendingWorldGrabRunnable
        pendingWorldGrabPointerId = MotionEvent.INVALID_POINTER_ID
        pendingWorldGrabView = null
        pendingWorldGrabRunnable = null
        if (view != null && runnable != null) {
            cancelDelayedAction(view, runnable)
        }
    }

    private fun cancelActiveWorldGrab() {
        if (worldGrabPointerId != MotionEvent.INVALID_POINTER_ID) {
            worldGrabPointerId = MotionEvent.INVALID_POINTER_ID
            onWorldGrabCancel()
        }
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
     * When [isDoubleTapEnabled] is true (and TalkBack touch exploration, HUD layout edit mode,
     * camera passthrough, and [CameraMode.MOUSELOOK] are all inactive), single-tap confirmation
     * is deferred by [ViewportTapDetector.doubleTapTimeoutMs] so a second tap within the window
     * triggers double-tap without firing single-tap `performClick`.
     */
    fun finishPointerUp(
        v: View,
        pointerId: Int,
        x: Float,
        y: Float,
        eventTimeMs: Long,
        invokePerformClick: () -> Unit = { v.performClick() },
    ): Boolean {
        if (touchInputSuppressed) return false
        val worldSv = v as? WorldSurfaceView
        val touchExploration = worldSv?.isTouchExplorationEnabled() == true
        val upTimeMs = if (touchExploration) lastDownTimeMs else eventTimeMs
        val passthroughActive = !isHudEditActive() && isCameraPassthroughActive()
        val doubleTapActive = isDoubleTapEnabled() &&
            !touchExploration &&
            !isHudEditActive() &&
            !passthroughActive &&
            cameraRig.mode != CameraMode.MOUSELOOK
        if (!doubleTapActive) {
            cancelPendingSingleTap()
            tapDetector.clearDoubleTapHistory()
            val tapped = handlePointerUp(pointerId, x, y, upTimeMs)
            tapDetector.clearDoubleTapHistory()
            if (!tapped) {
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
        const val DEFAULT_WORLD_GRAB_HOLD_TIMEOUT_MS = 250L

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
