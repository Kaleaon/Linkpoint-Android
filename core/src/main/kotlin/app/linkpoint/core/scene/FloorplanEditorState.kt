package app.linkpoint.core.scene

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/** Active interaction tool in the 2D Floorplan Editor. */
enum class FloorplanEditorTool {
    DRAW_WALL,
    ADD_DOORWAY,
    ADD_WINDOW,
    ERASE,
    PAN,
}

/** Result of hit-testing a 2D point against walls in a [FloorplanDocument]. */
data class FloorplanWallHit(
    val wallId: String,
    val offsetAlongMeters: Float,
    val distanceMeters: Float,
)

/**
 * Pure-JVM grid snapping, wall hit-testing, and starter room generators for the 2D Floorplan Editor.
 */
object FloorplanGeometryUtils {
    /**
     * Snaps [point] to the meter grid derived from [gridSettings].
     * When [BuildGridSettings.snapEnabled] is false, still snaps to [fallbackGridStepMeters]
     * if [forceGridSnap] is true, otherwise returns [point] unchanged.
     */
    fun snapPoint(
        point: FloorplanPoint,
        gridSettings: BuildGridSettings,
        forceGridSnap: Boolean = true,
        fallbackGridStepMeters: Float = gridSettings.effectiveLinearStepMeters,
    ): FloorplanPoint {
        val shouldSnap = gridSettings.snapEnabled || forceGridSnap
        if (!shouldSnap) return point
        val step = (if (gridSettings.snapEnabled) gridSettings.effectiveLinearStepMeters else fallbackGridStepMeters)
            .takeIf { it.isFinite() && it >= BuildGridSettings.MIN_GRID_UNIT_METERS }
            ?: BuildGridSettings.DEFAULT_GRID_UNIT_METERS
        return FloorplanPoint(
            x = snapScalar(point.x, step),
            y = snapScalar(point.y, step),
        )
    }

    private fun snapScalar(value: Float, step: Float): Float {
        if (!value.isFinite()) return 0f
        val snapped = round(value / step) * step
        return if (abs(snapped) < 1e-5f) 0f else snapped
    }

    /** Finds the closest wall within [maxDistanceMeters] of [point], returning its offset along the wall. */
    fun findClosestWall(
        point: FloorplanPoint,
        walls: List<FloorplanWallSegment>,
        maxDistanceMeters: Float = 0.75f,
    ): FloorplanWallHit? {
        var best: FloorplanWallHit? = null
        for (wall in walls) {
            val dx = wall.end.x - wall.start.x
            val dy = wall.end.y - wall.start.y
            val len = hypot(dx, dy)
            if (len < FloorplanCompiler.MIN_PRIM_DIM_METERS) continue
            val t = (((point.x - wall.start.x) * dx + (point.y - wall.start.y) * dy) / (len * len))
                .coerceIn(0f, 1f)
            val projX = wall.start.x + t * dx
            val projY = wall.start.y + t * dy
            val dist = hypot(point.x - projX, point.y - projY)
            if (dist <= maxDistanceMeters && (best == null || dist < best.distanceMeters)) {
                best = FloorplanWallHit(
                    wallId = wall.id,
                    offsetAlongMeters = t * len,
                    distanceMeters = dist,
                )
            }
        }
        return best
    }

    /** Builds a closed rectangular room centered at `(0, 0)` with [widthMeters] by [depthMeters]. */
    fun createRectangularRoomWalls(
        widthMeters: Float,
        depthMeters: Float,
        idPrefix: String = "wall",
    ): List<FloorplanWallSegment> {
        val hw = (widthMeters * 0.5f).coerceAtLeast(0.5f)
        val hd = (depthMeters * 0.5f).coerceAtLeast(0.5f)
        val sw = FloorplanPoint(-hw, -hd)
        val se = FloorplanPoint(hw, -hd)
        val ne = FloorplanPoint(hw, hd)
        val nw = FloorplanPoint(-hw, hd)
        return listOf(
            FloorplanWallSegment(id = "${idPrefix}_south", start = sw, end = se),
            FloorplanWallSegment(id = "${idPrefix}_east", start = se, end = ne),
            FloorplanWallSegment(id = "${idPrefix}_north", start = ne, end = nw),
            FloorplanWallSegment(id = "${idPrefix}_west", start = nw, end = sw),
        )
    }
}

/** Immutable snapshot of a [FloorplanEditorHistory] session for state persistence. */
data class FloorplanEditorHistorySnapshot(
    val current: FloorplanDocument,
    val undoStack: List<FloorplanDocument> = emptyList(),
    val redoStack: List<FloorplanDocument> = emptyList(),
)

/**
 * Pure-JVM bounded immutable undo/redo history for [FloorplanDocument] authoring sessions.
 */
class FloorplanEditorHistory(
    initialDocument: FloorplanDocument = FloorplanDocument(),
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val undoStack = ArrayDeque<FloorplanDocument>()
    private val redoStack = ArrayDeque<FloorplanDocument>()

    var current: FloorplanDocument = initialDocument
        private set

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Pushes [next] onto the history stack if it differs from [current], clearing redo history. */
    fun commit(next: FloorplanDocument): Boolean {
        if (next == current) return false
        undoStack.addLast(current)
        while (undoStack.size > maxEntries) {
            val _ = undoStack.removeFirst()
        }
        current = next
        redoStack.clear()
        return true
    }

    /** Reverts to the previous [FloorplanDocument] snapshot, or returns `null` if undo is empty. */
    fun undo(): FloorplanDocument? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    /** Re-applies the next undone [FloorplanDocument] snapshot, or returns `null` if redo is empty. */
    fun redo(): FloorplanDocument? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }

    /** Resets the history to [document] with empty undo and redo stacks. */
    fun reset(document: FloorplanDocument) {
        undoStack.clear()
        redoStack.clear()
        current = document
    }

    /**
     * Exports an immutable snapshot of [current], undo entries (oldest-to-newest), and redo
     * entries (oldest-to-newest), keeping at most [maxEntriesPerStack] most-recent entries per stack.
     */
    fun snapshot(maxEntriesPerStack: Int = maxEntries): FloorplanEditorHistorySnapshot {
        val cap = maxEntriesPerStack.coerceAtLeast(0)
        return FloorplanEditorHistorySnapshot(
            current = current,
            undoStack = if (cap == 0) emptyList() else undoStack.toList().takeLast(cap),
            redoStack = if (cap == 0) emptyList() else redoStack.toList().takeLast(cap),
        )
    }

    /**
     * Replaces [current] and both stacks from [snapshot], keeping at most [maxEntries] most-recent
     * entries per stack without exposing mutable internal queues.
     */
    fun restore(snapshot: FloorplanEditorHistorySnapshot) {
        undoStack.clear()
        redoStack.clear()
        val effectiveMax = maxEntries.coerceAtLeast(0)
        if (effectiveMax > 0) {
            for (entry in snapshot.undoStack.takeLast(effectiveMax)) {
                undoStack.addLast(entry)
            }
            for (entry in snapshot.redoStack.takeLast(effectiveMax)) {
                redoStack.addLast(entry)
            }
        }
        current = snapshot.current
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 64

        /** Rebuilds a [FloorplanEditorHistory] instance from [snapshot]. */
        fun fromSnapshot(
            snapshot: FloorplanEditorHistorySnapshot,
            maxEntries: Int = DEFAULT_MAX_ENTRIES,
        ): FloorplanEditorHistory = FloorplanEditorHistory(
            initialDocument = snapshot.current,
            maxEntries = maxEntries,
        ).apply {
            restore(snapshot)
        }
    }
}
