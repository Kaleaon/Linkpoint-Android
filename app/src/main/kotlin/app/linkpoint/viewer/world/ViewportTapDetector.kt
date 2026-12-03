package app.linkpoint.viewer.world

/**
 * Pure state machine discriminating short single-finger taps from camera pan drags and
 * multi-finger pinch-zoom gestures on the 3D viewport.
 *
 * - Camera pan deltas ([MoveResult.panDx], [MoveResult.panDy]) remain zero while a single finger
 *   stays within [touchSlopPx] Euclidean distance of the initial down point, preventing micro-jitter
 *   during taps from jerking camera yaw/pitch.
 * - Crossing [touchSlopPx] latches the gesture into drag mode so looking around never triggers
 *   accidental object touches on lift.
 * - Any secondary finger ([onPointerDown], [onPointerUp], or `pointerCount >= 2` in [onMove])
 *   permanently latches multi-touch for the remainder of the gesture so pinch-zooming never
 *   triggers an object pick or touch.
 */
class ViewportTapDetector(
    val touchSlopPx: Float = DEFAULT_TOUCH_SLOP_PX,
    val tapMaxDurationMs: Long = DEFAULT_TAP_MAX_DURATION_MS,
) {
    data class MoveResult(
        val isDragging: Boolean,
        val isPinching: Boolean,
        val panDx: Float = 0f,
        val panDy: Float = 0f,
        val pinchRatio: Float = 1f,
    )

    private var active = false
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var lastPinchSpread = 0f
    private var dragged = false
    private var multiTouch = false

    fun onDown(x: Float, y: Float, eventTimeMs: Long) {
        active = true
        downX = x
        downY = y
        downTimeMs = eventTimeMs
        lastX = x
        lastY = y
        lastPinchSpread = 0f
        dragged = false
        multiTouch = false
    }

    fun onPointerDown(spreadPx: Float) {
        if (!active) return
        multiTouch = true
        dragged = true
        lastPinchSpread = spreadPx.coerceAtLeast(1f)
    }

    fun onPointerUp(remainingX: Float, remainingY: Float) {
        if (!active) return
        multiTouch = true
        dragged = true
        lastX = remainingX
        lastY = remainingY
        lastPinchSpread = 0f
    }

    fun onMove(
        x: Float,
        y: Float,
        pointerCount: Int = 1,
        spreadPx: Float = 0f,
    ): MoveResult {
        if (!active) return MoveResult(isDragging = false, isPinching = false)
        if (pointerCount >= 2) {
            multiTouch = true
            dragged = true
            val curSpread = spreadPx.coerceAtLeast(1f)
            val ratio = if (lastPinchSpread > 0f) curSpread / lastPinchSpread else 1f
            lastPinchSpread = curSpread
            lastX = x
            lastY = y
            return MoveResult(isDragging = true, isPinching = true, pinchRatio = ratio)
        }
        if (!dragged) {
            val dxTotal = x - downX
            val dyTotal = y - downY
            if (dxTotal * dxTotal + dyTotal * dyTotal > touchSlopPx * touchSlopPx) {
                dragged = true
                lastX = x
                lastY = y
                return MoveResult(isDragging = true, isPinching = false, panDx = 0f, panDy = 0f)
            }
            return MoveResult(isDragging = false, isPinching = false)
        }
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        return MoveResult(isDragging = true, isPinching = false, panDx = dx, panDy = dy)
    }

    /** Returns true iff this gesture ended as a short single-finger tap within [touchSlopPx]. */
    fun onUp(x: Float, y: Float, eventTimeMs: Long): Boolean {
        if (!active) return false
        active = false
        if (dragged || multiTouch) return false
        val duration = eventTimeMs - downTimeMs
        if (duration < 0L || duration > tapMaxDurationMs) return false
        val dx = x - downX
        val dy = y - downY
        return dx * dx + dy * dy <= touchSlopPx * touchSlopPx
    }

    fun onCancel() {
        active = false
        dragged = true
        multiTouch = false
        lastPinchSpread = 0f
    }

    companion object {
        const val DEFAULT_TOUCH_SLOP_PX = 20f
        const val DEFAULT_TAP_MAX_DURATION_MS = 300L
    }
}
