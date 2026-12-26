package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.view.MotionEvent
import androidx.core.graphics.withTranslation
import app.linkpoint.core.DeviceTier
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Raw pointer sample extracted from an Android [MotionEvent] (including historical samples). */
internal data class StylusPointerSample(
    val x: Float,
    val y: Float,
    val pressure: Float,
    val tilt: Float,
    val orientation: Float,
    val toolType: Int,
    val buttonState: Int,
    val eventTimeMs: Long,
)

/** Active brush parameters controlled by the sketchpad toolbar. */
internal data class SketchBrushConfig(
    val colorArgb: Int = 0xFFE63946.toInt(),
    val baseRadiusPx: Float = 8f,
    val baseOpacity: Float = 1f,
    val isEraser: Boolean = false,
)

/** Resolved, pressure- and tilt-modulated dab point along a [SketchStrokePath]. */
internal data class SketchStrokePoint(
    val x: Float,
    val y: Float,
    val radiusPx: Float,
    val opacity: Float,
    val tilt: Float,
    val orientation: Float,
)

/** Immutable committed or active stroke path stored in bounded undo/redo history. */
internal data class SketchStrokePath(
    val points: List<SketchStrokePoint>,
    val colorArgb: Int,
    val isEraser: Boolean,
)

/** High-level routing decision for an incoming touch/stylus gesture. */
internal enum class SketchPointerRoute {
    DRAW,
    PAN_ZOOM,
    REJECT_PALM,
}

/**
 * Pure, JVM-testable stylus stroke, pressure/tilt modulation, palm rejection, and bounded
 * undo/redo engine for the in-viewer 2D UV sketchpad.
 *
 * - Reads `AXIS_PRESSURE`, `AXIS_TILT`, `AXIS_ORIENTATION`, `TOOL_TYPE_ERASER`, and
 *   `BUTTON_STYLUS_PRIMARY` to modulate stroke width, opacity, and transparent erasing.
 * - Rejects palm touches while a stylus is active, routes finger touches to pan/zoom once a
 *   stylus is detected, and falls back to single-finger drawing on non-stylus devices.
 */
internal class StylusStrokeEngine(
    internal val maxHistorySteps: Int = DEFAULT_MAX_HISTORY_STEPS,
) {
    constructor(deviceTier: DeviceTier) : this(maxHistorySteps = maxHistoryStepsForTier(deviceTier))
    private sealed interface HistoryCommand {
        data class AddStroke(val stroke: SketchStrokePath) : HistoryCommand

        data class ClearCanvas(val clearedStrokes: List<SketchStrokePath>) : HistoryCommand
    }

    private val currentStrokes = ArrayList<SketchStrokePath>()
    private val undoStack = ArrayList<HistoryCommand>()
    private val redoStack = ArrayList<HistoryCommand>()
    private var activePoints: MutableList<SketchStrokePoint>? = null
    private var activeColorArgb: Int = 0xFFFFFFFF.toInt()
    private var activeIsEraser: Boolean = false

    /** True once any [MotionEvent.TOOL_TYPE_STYLUS] or [MotionEvent.TOOL_TYPE_ERASER] event is observed. */
    var stylusDetected: Boolean = false
        private set

    /** True while a stylus/eraser tip is currently down on the canvas. */
    var stylusDown: Boolean = false
        private set

    /** Allows manual override of finger-drawing fallback (enabled by default on non-stylus devices). */
    var fingerDrawFallbackEnabled: Boolean = true

    val committedStrokes: List<SketchStrokePath>
        get() = currentStrokes.toList()

    val hasCommittedStrokes: Boolean
        get() = currentStrokes.isNotEmpty()

    val activeStroke: SketchStrokePath?
        get() = activePoints?.let { pts ->
            if (pts.isEmpty()) null else SketchStrokePath(pts.toList(), activeColorArgb, activeIsEraser)
        }

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    val isStrokeInProgress: Boolean
        get() = activePoints != null

    /**
     * Decide whether an incoming pointer event should draw, pan/zoom, or be rejected as palm contact.
     */
    fun routePointer(
        actionMasked: Int,
        toolType: Int,
        pointerCount: Int,
    ): SketchPointerRoute {
        if (isStylusOrEraser(toolType)) {
            stylusDetected = true
            when (actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_MOVE,
                -> stylusDown = true

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_POINTER_UP,
                MotionEvent.ACTION_CANCEL,
                -> stylusDown = false
            }
            return SketchPointerRoute.DRAW
        }

        // Non-stylus pointer (finger / unknown):
        if (stylusDown) {
            return SketchPointerRoute.REJECT_PALM
        }
        if (pointerCount >= 2) {
            return SketchPointerRoute.PAN_ZOOM
        }
        if (stylusDetected) {
            // Once a stylus is active in this session, single-finger gestures pan/zoom cleanly.
            return SketchPointerRoute.PAN_ZOOM
        }
        return if (fingerDrawFallbackEnabled) SketchPointerRoute.DRAW else SketchPointerRoute.PAN_ZOOM
    }

    /** Begin a new stroke from [sample] using [config]. */
    fun beginStroke(
        sample: StylusPointerSample,
        config: SketchBrushConfig,
    ): SketchStrokePoint {
        if (isStylusOrEraser(sample.toolType)) {
            stylusDetected = true
            stylusDown = true
        }
        val eraser = isEffectiveEraser(sample.toolType, sample.buttonState, config)
        val point = computeStrokePoint(sample, config)
        activeColorArgb = config.colorArgb
        activeIsEraser = eraser
        activePoints = ArrayList<SketchStrokePoint>().apply {
            val _ = add(point)
        }
        return point
    }

    /** Append one or more samples to the active stroke, filtering sub-pixel jitter. */
    fun appendSamples(
        samples: List<StylusPointerSample>,
        config: SketchBrushConfig,
    ): Boolean {
        val pts = activePoints ?: return false
        var added = false
        for (sample in samples) {
            val next = computeStrokePoint(sample, config)
            val prev = pts.lastOrNull()
            if (prev == null || hypot((next.x - prev.x).toDouble(), (next.y - prev.y).toDouble()) >= MIN_POINT_DISTANCE_PX) {
                val _ = pts.add(next)
                added = true
            }
        }
        return added
    }

    /** Commit the active stroke into bounded undo history and clear redo stack. */
    fun endStroke(): SketchStrokePath? {
        stylusDown = false
        val pts = activePoints ?: return null
        activePoints = null
        if (pts.isEmpty()) return null
        val path = SketchStrokePath(
            points = pts.toList(),
            colorArgb = activeColorArgb,
            isEraser = activeIsEraser,
        )
        val _ = currentStrokes.add(path)
        while (currentStrokes.size > maxHistorySteps) {
            val _ = currentStrokes.removeAt(0)
        }
        pushUndoCommand(HistoryCommand.AddStroke(path))
        redoStack.clear()
        return path
    }

    /** Discard an in-progress stroke (e.g. when a second finger initiates pinch-zoom). */
    fun cancelStroke() {
        stylusDown = false
        activePoints = null
    }

    /** Undo the most recent committed stroke or canvas clear. Returns true if state changed. */
    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val command = undoStack.removeAt(undoStack.lastIndex)
        when (command) {
            is HistoryCommand.AddStroke -> {
                if (currentStrokes.isNotEmpty()) {
                    val _ = currentStrokes.removeAt(currentStrokes.lastIndex)
                }
            }

            is HistoryCommand.ClearCanvas -> {
                currentStrokes.clear()
                val _ = currentStrokes.addAll(command.clearedStrokes)
            }
        }
        val _ = redoStack.add(command)
        return true
    }

    /** Redo the most recently undone stroke or canvas clear. Returns true if state changed. */
    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        val command = redoStack.removeAt(redoStack.lastIndex)
        when (command) {
            is HistoryCommand.AddStroke -> {
                val _ = currentStrokes.add(command.stroke)
                while (currentStrokes.size > maxHistorySteps) {
                    val _ = currentStrokes.removeAt(0)
                }
            }

            is HistoryCommand.ClearCanvas -> {
                currentStrokes.clear()
            }
        }
        pushUndoCommand(command)
        return true
    }

    /**
     * Clear all committed strokes as a reversible undo history step.
     * Returns true if committed strokes were cleared, or false if the canvas was already empty.
     */
    fun clearAll(): Boolean {
        activePoints = null
        stylusDown = false
        if (currentStrokes.isEmpty()) return false
        val cleared = currentStrokes.toList()
        currentStrokes.clear()
        pushUndoCommand(HistoryCommand.ClearCanvas(cleared))
        redoStack.clear()
        return true
    }

    /**
     * Release expendable undo/redo history in response to Android memory trims while preserving
     * [currentStrokes] so the user does not lose active canvas edits.
     *
     * - Normal trim: clears [redoStack].
     * - Aggressive trim: also drops older [HistoryCommand.ClearCanvas] full-stroke snapshots
     *   (and any unreachable history entries preceding them) from [undoStack].
     */
    fun trimMemory(aggressive: Boolean) {
        redoStack.clear()
        if (aggressive && undoStack.size > 1) {
            var lastOlderClearIndex = -1
            for (i in 0 until undoStack.lastIndex) {
                if (undoStack[i] is HistoryCommand.ClearCanvas) {
                    lastOlderClearIndex = i
                }
            }
            if (lastOlderClearIndex >= 0) {
                undoStack.subList(0, lastOlderClearIndex + 1).clear()
            }
        }
    }

    private fun pushUndoCommand(command: HistoryCommand) {
        val _ = undoStack.add(command)
        while (undoStack.size > maxHistorySteps) {
            val _ = undoStack.removeAt(0)
        }
    }

    /**
     * Rasterize the optional [baseBitmap] and all committed + active strokes into [targetBitmap].
     * Eraser strokes clear pixels to transparent alpha (`PorterDuff.Mode.CLEAR`).
     */
    fun rasterizeTo(
        targetBitmap: Bitmap,
        baseBitmap: Bitmap? = null,
    ) {
        val canvas = Canvas(targetBitmap)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (baseBitmap != null && !baseBitmap.isRecycled) {
            canvas.drawBitmap(baseBitmap, 0f, 0f, null)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val clearXfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        for (stroke in currentStrokes) {
            drawStroke(canvas, stroke, paint, clearXfermode)
        }
        activeStroke?.let { drawStroke(canvas, it, paint, clearXfermode) }
    }

    private fun drawStroke(
        canvas: Canvas,
        stroke: SketchStrokePath,
        paint: Paint,
        clearXfermode: PorterDuffXfermode,
    ) {
        val pts = stroke.points
        if (pts.isEmpty()) return
        if (stroke.isEraser) {
            paint.xfermode = clearXfermode
            paint.color = Color.TRANSPARENT
        } else {
            paint.xfermode = null
        }

        if (pts.size == 1) {
            drawDab(canvas, pts[0], stroke.colorArgb, stroke.isEraser, paint)
            return
        }

        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val dist = hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
            val stepPx = max(1f, minOf(a.radiusPx, b.radiusPx) * 0.35f)
            val steps = max(1, (dist / stepPx).roundToInt())
            for (s in 0..steps) {
                val t = s.toFloat() / steps.toFloat()
                val interp = SketchStrokePoint(
                    x = a.x + (b.x - a.x) * t,
                    y = a.y + (b.y - a.y) * t,
                    radiusPx = a.radiusPx + (b.radiusPx - a.radiusPx) * t,
                    opacity = a.opacity + (b.opacity - a.opacity) * t,
                    tilt = a.tilt + (b.tilt - a.tilt) * t,
                    orientation = a.orientation + (b.orientation - a.orientation) * t,
                )
                drawDab(canvas, interp, stroke.colorArgb, stroke.isEraser, paint)
            }
        }
    }

    private fun drawDab(
        canvas: Canvas,
        point: SketchStrokePoint,
        colorArgb: Int,
        isEraser: Boolean,
        paint: Paint,
    ) {
        if (!isEraser) {
            val baseAlpha = (colorArgb ushr 24) and 0xFF
            val finalAlpha = (baseAlpha * point.opacity.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
            paint.color = (finalAlpha shl 24) or (colorArgb and 0x00FFFFFF)
        }
        val tiltNorm = (point.tilt.coerceIn(0f, HALF_PI) / HALF_PI)
        if (tiltNorm > 0.15f) {
            // Subtle directional tilt ellipse for natural pencil/chisel shading.
            val major = point.radiusPx
            val minor = max(1f, point.radiusPx * (1f - 0.35f * tiltNorm))
            val angleDeg = (point.orientation * 180.0 / PI).toFloat()
            canvas.withTranslation(point.x, point.y) {
                rotate(angleDeg)
                drawOval(-major, -minor, major, minor, paint)
            }
        } else {
            canvas.drawCircle(point.x, point.y, max(0.75f, point.radiusPx), paint)
        }
    }

    companion object {
        internal const val CONSTRAINED_MAX_HISTORY_STEPS: Int = 15
        internal const val DEFAULT_MAX_HISTORY_STEPS: Int = 40
        private const val MIN_POINT_DISTANCE_PX: Float = 0.5f
        private const val HALF_PI: Float = (PI / 2.0).toFloat()

        internal fun maxHistoryStepsForTier(deviceTier: DeviceTier): Int = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED_MAX_HISTORY_STEPS
            DeviceTier.STANDARD, DeviceTier.HIGH_END -> DEFAULT_MAX_HISTORY_STEPS
        }

        fun isStylusOrEraser(toolType: Int): Boolean = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

        /**
         * True when the active input should erase to transparent alpha: either toolbar eraser
         * is toggled, the stylus hardware eraser end (`TOOL_TYPE_ERASER`) is touching, or the
         * stylus primary side button (`BUTTON_STYLUS_PRIMARY`) is held.
         */
        fun isEffectiveEraser(
            toolType: Int,
            buttonState: Int,
            config: SketchBrushConfig,
        ): Boolean = config.isEraser ||
            toolType == MotionEvent.TOOL_TYPE_ERASER ||
            (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

        /**
         * Map raw `AXIS_PRESSURE` and `AXIS_TILT` into smooth brush width and opacity modulation.
         */
        fun computeStrokePoint(
            sample: StylusPointerSample,
            config: SketchBrushConfig,
        ): SketchStrokePoint {
            val rawPressure = if (!isStylusOrEraser(sample.toolType) && sample.pressure <= 0f) {
                0.65f
            } else {
                sample.pressure.coerceIn(0f, 1f)
            }
            val tiltClamped = sample.tilt.coerceIn(0f, HALF_PI)
            val tiltNorm = tiltClamped / HALF_PI

            // Smooth pressure curve: gentle light-touch taper up to full width, widened by tilt.
            val pressureWidthFactor = 0.25f + 0.75f * rawPressure
            val tiltWidthFactor = 1f + 0.65f * tiltNorm
            val radiusPx = max(0.75f, config.baseRadiusPx.coerceAtLeast(1f) * pressureWidthFactor * tiltWidthFactor)

            // Pressure builds opacity smoothly; tilting softens opacity slightly like pencil shading.
            val pressureOpacityFactor = 0.30f + 0.70f * rawPressure
            val tiltOpacityFactor = 1f - 0.25f * tiltNorm
            val opacity = (config.baseOpacity.coerceIn(0.05f, 1f) * pressureOpacityFactor * tiltOpacityFactor)
                .coerceIn(0.05f, 1f)

            return SketchStrokePoint(
                x = sample.x,
                y = sample.y,
                radiusPx = radiusPx,
                opacity = opacity,
                tilt = tiltClamped,
                orientation = sample.orientation,
            )
        }

        /**
         * Extract historical and current pointer samples from an Android [MotionEvent], reading
         * `AXIS_PRESSURE`, `AXIS_TILT`, `AXIS_ORIENTATION`, `toolType`, and `buttonState`.
         */
        fun extractMotionSamples(
            event: MotionEvent,
            pointerIndex: Int,
            viewToCanvas: (Float, Float) -> Pair<Float, Float>,
        ): List<StylusPointerSample> {
            val toolType = event.getToolType(pointerIndex)
            val buttonState = event.buttonState
            val historySize = event.historySize
            val out = ArrayList<StylusPointerSample>(historySize + 1)
            for (h in 0 until historySize) {
                val (cx, cy) = viewToCanvas(
                    event.getHistoricalX(pointerIndex, h),
                    event.getHistoricalY(pointerIndex, h),
                )
                val _ = out.add(
                    StylusPointerSample(
                        x = cx,
                        y = cy,
                        pressure = event.getHistoricalAxisValue(MotionEvent.AXIS_PRESSURE, pointerIndex, h),
                        tilt = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, h),
                        orientation = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex, h),
                        toolType = toolType,
                        buttonState = buttonState,
                        eventTimeMs = event.getHistoricalEventTime(h),
                    ),
                )
            }
            val (cx, cy) = viewToCanvas(event.getX(pointerIndex), event.getY(pointerIndex))
            val _ = out.add(
                StylusPointerSample(
                    x = cx,
                    y = cy,
                    pressure = event.getAxisValue(MotionEvent.AXIS_PRESSURE, pointerIndex),
                    tilt = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex),
                    orientation = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex),
                    toolType = toolType,
                    buttonState = buttonState,
                    eventTimeMs = event.eventTime,
                ),
            )
            return out
        }

        /** Compute the unit direction vector of a stylus tilt orientation (useful for tests/overlays). */
        fun orientationUnitVector(orientationRad: Float): Pair<Float, Float> = sin(orientationRad.toDouble()).toFloat() to -cos(orientationRad.toDouble()).toFloat()
    }
}

/**
 * Throttles live GPU mip-chain rebuilds and texture uploads during active strokes so Filament
 * and OpenGL ES frame pacing stays smooth, while guaranteeing an immediate flush on stroke-end.
 */
internal class LocalTextureHotReloadThrottler(
    private var minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private var dirty: Boolean = false
    private var lastFlushMs: Long = Long.MIN_VALUE

    internal val currentMinIntervalMs: Long
        get() = minIntervalMs

    fun setMinIntervalMs(intervalMs: Long) {
        minIntervalMs = intervalMs.coerceAtLeast(DEFAULT_MIN_INTERVAL_MS)
    }

    fun markDirty() {
        dirty = true
    }

    /** True if the canvas is dirty and at least [minIntervalMs] have elapsed since the last flush. */
    fun shouldFlushMidStroke(nowMs: Long = clockMs()): Boolean {
        if (!dirty) return false
        if (lastFlushMs == Long.MIN_VALUE) return true
        return (nowMs - lastFlushMs) >= minIntervalMs
    }

    /** True whenever any uncommitted stroke edits are pending at stroke-end. */
    fun shouldFlushOnStrokeEnd(): Boolean = dirty

    fun recordFlushed(nowMs: Long = clockMs()) {
        dirty = false
        lastFlushMs = nowMs
    }

    /** Restore pending dirty state after a failed reload so subsequent retries or Promote flush the latest pixels. */
    fun recordFlushFailed() {
        dirty = true
    }

    fun reset() {
        dirty = false
        lastFlushMs = Long.MIN_VALUE
    }

    companion object {
        /** Bounded ~6.6 Hz live mid-stroke upload cap to keep GPU frame pacing smooth. */
        internal const val DEFAULT_MIN_INTERVAL_MS: Long = 150L

        /** Reduced ~2.5 Hz mid-stroke upload cap while normal memory pressure is active. */
        internal const val MEMORY_PRESSURE_MIN_INTERVAL_MS: Long = 400L

        /** Reduced ~1.3 Hz mid-stroke upload cap while aggressive memory pressure is active. */
        internal const val AGGRESSIVE_MEMORY_PRESSURE_MIN_INTERVAL_MS: Long = 750L
    }
}
