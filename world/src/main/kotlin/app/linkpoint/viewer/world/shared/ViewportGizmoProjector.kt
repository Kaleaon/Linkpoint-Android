package app.linkpoint.viewer.world.shared

import android.view.MotionEvent
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.LIGHT_MAX_RADIUS
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldAabb
import app.linkpoint.core.scene.WorldPicker
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Active manipulation mode for Build Studio 3D viewport gizmos. */
enum class GizmoMode {
    TRANSLATE,
    ROTATE,
    SCALE,
    MEASURE,
}

/** Identifies one of the two draggable tape-measure endpoints in [GizmoMode.MEASURE]. */
enum class MeasurePinId {
    POINT_A,
    POINT_B,
}

/** Coordinate space for Build Studio 3D viewport gizmo axes. */
enum class GizmoCoordFrame {
    WORLD,
    LOCAL,
    REFERENCE,
    ;

    companion object {
        /** Maps a Build Studio [BuildCoordinateFrame] to its corresponding [GizmoCoordFrame]. */
        fun fromBuildCoordinateFrame(frame: BuildCoordinateFrame): GizmoCoordFrame = when (frame) {
            BuildCoordinateFrame.WORLD -> WORLD
            BuildCoordinateFrame.LOCAL -> LOCAL
            BuildCoordinateFrame.REFERENCE -> REFERENCE
        }
    }
}

/** Canonical primary axis of a 3D transform or joint rotation gizmo. */
enum class GizmoAxis {
    X,
    Y,
    Z,
}

/** Identifies a hit-testable handle in the screen-projected gizmo overlay. */
sealed interface GizmoHandleId {
    /** An X, Y, or Z axis handle (arrow, scale stem, or rotation arc). */
    data class Axis(val axis: GizmoAxis) : GizmoHandleId

    /** A projected avatar skeleton joint pin selectable in Avatar Poser mode. */
    data class JointPin(
        val boneName: String,
        val displayName: String,
    ) : GizmoHandleId

    /** A draggable tape-measure endpoint pin (Point A or Point B) in Measure mode. */
    data class MeasurePin(val pin: MeasurePinId) : GizmoHandleId

    /** A draggable 3D IK limb end-effector handle (wrist or ankle) in Avatar Poser IK mode. */
    data class IkEffector(
        val limb: IkLimb,
        val boneName: String,
        val displayName: String,
    ) : GizmoHandleId
}

/** Screen-space projection of one X/Y/Z axis handle (linear stem or rotation arc). */
data class ProjectedAxisHandle(
    val axis: GizmoAxis,
    val originX: Float,
    val originY: Float,
    val tipX: Float,
    val tipY: Float,
    val arcPoints: List<Pair<Float, Float>> = emptyList(),
    val worldAxisDir: Vec3,
    val worldTangentRef: Vec3,
    val depth: Float,
)

/** Screen-space projection of one selectable Avatar Poser skeleton joint pin. */
data class ProjectedJointPin(
    val boneName: String,
    val displayName: String,
    val screenX: Float,
    val screenY: Float,
    val depth: Float,
    val selected: Boolean,
    val hasOverride: Boolean,
)

/** Screen-space projection of one draggable 2-bone IK limb end-effector handle (wrist/ankle). */
data class ProjectedIkEffector(
    val limb: IkLimb,
    val boneName: String,
    val displayName: String,
    val worldPoint: Vec3,
    val screenX: Float,
    val screenY: Float,
    val depth: Float,
    val selected: Boolean,
    val grounded: Boolean,
)

/** Screen-space projection of a pinned tape-measure endpoint (Point A or Point B). */
data class ProjectedMeasurePin(
    val pin: MeasurePinId,
    val worldPoint: Vec3,
    val screenX: Float,
    val screenY: Float,
    val depth: Float,
)

/** Screen-space projection of the active tape-measure ruler segment and metric deltas. */
data class ProjectedMeasureRuler(
    val pointA: ProjectedMeasurePin?,
    val pointB: ProjectedMeasurePin?,
    val hasSegment: Boolean,
    val totalMeters: Float,
    val deltaX: Float,
    val deltaY: Float,
    val deltaZ: Float,
    val midpointScreenX: Float,
    val midpointScreenY: Float,
    val endTickAStart: Pair<Float, Float>? = null,
    val endTickAEnd: Pair<Float, Float>? = null,
    val endTickBStart: Pair<Float, Float>? = null,
    val endTickBEnd: Pair<Float, Float>? = null,
)

/** Pure 3D face-to-face clearance gap between two world-space bounding boxes along one axis. */
data class WorldClearanceSpan(
    val fromLocalId: Long,
    val toLocalId: Long,
    val axis: GizmoAxis,
    val gapMeters: Float,
    val startWorld: Vec3,
    val endWorld: Vec3,
    val overlaps: Boolean = false,
)

/** Screen-space projection of a face-to-face bounding-box clearance span between two linksets. */
data class ProjectedClearanceSpan(
    val fromLocalId: Long,
    val toLocalId: Long,
    val axis: GizmoAxis,
    val gapMeters: Float,
    val startWorld: Vec3,
    val endWorld: Vec3,
    val startScreenX: Float,
    val startScreenY: Float,
    val endScreenX: Float,
    val endScreenY: Float,
    val midpointScreenX: Float,
    val midpointScreenY: Float,
    val overlaps: Boolean = false,
)

/** Screen-space projection of a proportional standing avatar-height clearance silhouette. */
data class ProjectedAvatarSilhouette(
    val anchorWorld: Vec3,
    val heightMeters: Float,
    val shoulderWidthMeters: Float,
    val footScreenX: Float,
    val footScreenY: Float,
    val headScreenX: Float,
    val headScreenY: Float,
    val shoulderLeftScreenX: Float,
    val shoulderLeftScreenY: Float,
    val shoulderRightScreenX: Float,
    val shoulderRightScreenY: Float,
    val hipLeftScreenX: Float,
    val hipLeftScreenY: Float,
    val hipRightScreenX: Float,
    val hipRightScreenY: Float,
    val screenHeightPx: Float,
    val clearanceInsufficient: Boolean,
    val measuredVerticalClearanceMeters: Float? = null,
)

/** Immutable snapshot of tape-measure projection state carried inside [ProjectedGizmoState]. */
data class ProjectedMeasureState(
    val ruler: ProjectedMeasureRuler? = null,
    val clearanceSpans: List<ProjectedClearanceSpan> = emptyList(),
    val avatarSilhouette: ProjectedAvatarSilhouette? = null,
    val showAvatarSilhouette: Boolean = false,
    val avatarHeightMeters: Float = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
)

/** Screen-space projection of a terrain-conforming 3D sculpt brush ring. */
data class ProjectedTerrainBrushRing(
    val centerWorld: Vec3,
    val centerScreenX: Float,
    val centerScreenY: Float,
    val radiusMeters: Float,
    val outerRingPoints: List<Pair<Float, Float>>,
    val innerRingPoints: List<Pair<Float, Float>>,
    val actionLabel: String,
    val isActiveStroke: Boolean = false,
    val isSampleMode: Boolean = false,
    val isBlocked: Boolean = false,
    val pressure: Float = 0f,
    val lockedHeightMeters: Float? = null,
    /** Indices of visible points which must start a new contour rather than bridge a clipped arc. */
    val outerRingSegmentStarts: List<Int> = emptyList(),
    val innerRingSegmentStarts: List<Int> = emptyList(),
    val outerRingClosed: Boolean = true,
    val innerRingClosed: Boolean = true,
)

/** Screen-space projection of a single 3D ring contour split cleanly across near-plane clips. */
data class ProjectedRingContour(
    val points: List<Pair<Float, Float>>,
    val segmentStarts: List<Int> = emptyList(),
    val closed: Boolean = true,
)

/** Screen-space projection of a selected point light's 3D radius wireframe sphere (XY, XZ, YZ rings). */
data class ProjectedLightRadiusSphere(
    val localId: Long,
    val centerWorld: Vec3,
    val radiusMeters: Float,
    val colorR: Float,
    val colorG: Float,
    val colorB: Float,
    val intensity: Float,
    val rings: List<ProjectedRingContour>,
    val labelScreenX: Float? = null,
    val labelScreenY: Float? = null,
)

/** Screen-space projection of one 3D wireframe edge segment. */
data class ProjectedWireframeEdge(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
)

/** Screen-space projection of a selected object's 12-edge oriented bounding box for hidden selection display. */
data class ProjectedHiddenSelectionOutline(
    val localId: Long,
    val edges: List<ProjectedWireframeEdge>,
)

/**
 * Screen-space projection of a prim's `llSetSoundRadius` world-axis-aligned cube bounds (`±radius`)
 * and inner 10% outer-fade boundary (`±radius * 0.9`), matching `SpatialAudio.spatialize`.
 */
data class ProjectedSoundRadiusBounds(
    val localId: Long,
    val centerWorld: Vec3,
    val radiusMeters: Float,
    val outerCubeEdges: List<ProjectedWireframeEdge>,
    val innerFadeCubeEdges: List<ProjectedWireframeEdge>,
    val labelScreenX: Float? = null,
    val labelScreenY: Float? = null,
)

/**
 * Immutable snapshot of the active screen-projected gizmo published by [ViewportGizmoController]
 * and rendered by `ViewportGizmoOverlay` on both Filament (`WorldRenderer`) and OpenGL ES
 * (`GlesWorldRenderer`).
 */
data class ProjectedGizmoState(
    val active: Boolean = false,
    val isPoserMode: Boolean = false,
    val mode: GizmoMode = GizmoMode.TRANSLATE,
    val coordFrame: GizmoCoordFrame = GizmoCoordFrame.WORLD,
    val snapEnabled: Boolean = false,
    val pivotWorld: Vec3 = Vec3.ZERO,
    val pivotScreenX: Float = 0f,
    val pivotScreenY: Float = 0f,
    val pivotBasisRot: Quat = Quat.IDENTITY,
    val worldHandleLengthMeters: Float = 1f,
    val handles: List<ProjectedAxisHandle> = emptyList(),
    val jointPins: List<ProjectedJointPin> = emptyList(),
    val ikEffectors: List<ProjectedIkEffector> = emptyList(),
    val poserIkMode: Boolean = false,
    val hoveredHandle: GizmoHandleId? = null,
    val activeHandle: GizmoHandleId? = null,
    val deltaLabel: String? = null,
    val selectedBoneName: String? = null,
    val locked: Boolean = false,
    val measureState: ProjectedMeasureState? = null,
    val terrainBrush: ProjectedTerrainBrushRing? = null,
    val lightRadiusSpheres: List<ProjectedLightRadiusSphere> = emptyList(),
    val soundRadiusBounds: List<ProjectedSoundRadiusBounds> = emptyList(),
    val hiddenSelectionOutlines: List<ProjectedHiddenSelectionOutline> = emptyList(),
) {
    companion object {
        val INACTIVE = ProjectedGizmoState()
    }
}

/** Result of quantizing a continuous drag value to a discrete snap increment. */
data class GizmoSnapResult(
    val value: Float,
    val stepIndex: Int,
)

/**
 * Pure-Kotlin 3D-to-2D gizmo projection, screen-space hit-testing, and ray-space drag solver
 * shared identically by Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Uses [WorldLabelProjector.projectWorldPoint] for screen projection and [WorldPicker.screenToRay]
 * for pointer ray construction so no GPU shaders or backend-specific render passes are needed.
 */
object ViewportGizmoProjector {
    /** Minimum touch target radius for finger inputs (`>= 48dp` accessibility/ergonomics floor). */
    const val FINGER_HIT_RADIUS_DP: Float = 48f

    /** Tighter precision hit radius for `TOOL_TYPE_STYLUS` / `TOOL_TYPE_ERASER` inputs and hover. */
    const val STYLUS_HIT_RADIUS_DP: Float = 22f

    /** Target screen-space length of linear Build Studio axis handles in dp. */
    const val BUILD_HANDLE_LENGTH_DP: Float = 76f

    /** Target screen-space radius of Build Studio rotation arcs in dp. */
    const val BUILD_ROTATE_RADIUS_DP: Float = 68f

    /** Target screen-space radius of Avatar Poser joint rotation arcs in dp. */
    const val POSER_ROTATE_RADIUS_DP: Float = 56f

    /** Number of line segments per projected 360-degree rotation ring. */
    const val ARC_SEGMENT_COUNT: Int = 28

    /** Number of perimeter segments sampled for the terrain-conforming sculpt brush ring. */
    const val TERRAIN_RING_SEGMENT_COUNT: Int = 36

    /** Number of perimeter segments sampled per orthogonal ring of a light radius wireframe sphere. */
    const val LIGHT_RADIUS_RING_SEGMENTS: Int = 36

    /** Upper bound on projected light radius spheres per frame to keep frame time flat on constrained devices. */
    const val MAX_PROJECTED_LIGHT_SPHERES: Int = 16

    /** Upper bound on projected hidden selection bounding boxes per frame for large multi-selections. */
    const val MAX_PROJECTED_HIDDEN_OUTLINES: Int = 32

    /** Minimum positive light radius (meters) required to project a wireframe sphere. */
    const val MIN_LIGHT_RADIUS_METERS: Float = 0.01f

    /** Upper bound on projected sound radius cubes per frame. */
    const val MAX_PROJECTED_SOUND_BOUNDS: Int = 16

    /** Minimum positive sound radius (meters) required to project an `llSetSoundRadius` cube. */
    const val MIN_SOUND_RADIUS_METERS: Float = 0.01f

    /** Maximum sound radius (meters) projected for an `llSetSoundRadius` cube. */
    const val MAX_SOUND_RADIUS_METERS: Float = 256f

    /** Inner fade-start ratio matching `SpatialAudio.spatialize` (10% outer fade zone). */
    const val SOUND_FADE_INNER_RATIO: Float = 0.9f

    /** Small vertical lift (metres) so the projected brush ring sits cleanly above terrain triangles. */
    const val TERRAIN_RING_SURFACE_LIFT_METERS: Float = 0.06f

    /** Minimum allowed prim scale dimension in meters (Second Life prim limit). */
    const val MIN_PRIM_SCALE_METERS: Float = 0.01f

    /** Maximum allowed prim scale dimension in meters (Second Life prim limit). */
    const val MAX_PRIM_SCALE_METERS: Float = 64f

    /** Supported standing avatar clearance height presets in meters. */
    val AVATAR_HEIGHT_PRESETS_METERS: List<Float> = listOf(1.8f, 2.0f, 2.2f)

    /** Default standing avatar clearance silhouette height in meters. */
    const val DEFAULT_AVATAR_HEIGHT_METERS: Float = 2.0f

    /** Half-length of screen-space perpendicular ruler end-ticks in dp. */
    const val MEASURE_TICK_HALF_LENGTH_DP: Float = 8f

    private const val MIN_WORLD_HANDLE_METERS: Float = 0.08f
    private const val MAX_WORLD_HANDLE_METERS: Float = 16f
    private const val EPSILON: Float = 1e-5f
    private const val CLEARANCE_GAP_EPSILON: Float = 1e-4f
    private const val MAX_CLEARANCE_LINKSETS: Int = 6
    private const val AVATAR_SHOULDER_RATIO: Float = 0.24f
    private const val AVATAR_HIP_RATIO: Float = 0.17f
    private const val AVATAR_SHOULDER_HEIGHT_RATIO: Float = 0.80f
    private const val AVATAR_HIP_HEIGHT_RATIO: Float = 0.50f
    private const val MIN_VERTICAL_CLEARANCE_CHECK_METERS: Float = 0.05f

    /** Cycles through [AVATAR_HEIGHT_PRESETS_METERS] (1.8 m -> 2.0 m -> 2.2 m -> 1.8 m). */
    fun nextAvatarHeightPreset(currentMeters: Float): Float {
        val idx = AVATAR_HEIGHT_PRESETS_METERS.indexOfFirst { abs(it - currentMeters) < 0.05f }
        return if (idx < 0) {
            AVATAR_HEIGHT_PRESETS_METERS.first()
        } else {
            AVATAR_HEIGHT_PRESETS_METERS[(idx + 1) % AVATAR_HEIGHT_PRESETS_METERS.size]
        }
    }

    /**
     * Computes face-to-face bounding-box clearance spans along X, Y, and Z between [fromBounds]
     * and [toBounds]. Emits one [WorldClearanceSpan] for every axis on which the two AABBs have a
     * positive separation (`> 1e-4 m`).
     */
    fun computeAabbClearanceSpans(
        fromLocalId: Long,
        fromBounds: WorldAabb,
        toLocalId: Long,
        toBounds: WorldAabb,
    ): List<WorldClearanceSpan> {
        val spans = ArrayList<WorldClearanceSpan>(3)
        for (axis in AlignAxis.entries) {
            val fromMin = fromBounds.minOn(axis)
            val fromMax = fromBounds.maxOn(axis)
            val toMin = toBounds.minOn(axis)
            val toMax = toBounds.maxOn(axis)

            val startCoord: Float
            val endCoord: Float
            val gap: Float
            when {
                toMin > fromMax + CLEARANCE_GAP_EPSILON -> {
                    startCoord = fromMax
                    endCoord = toMin
                    gap = toMin - fromMax
                }

                fromMin > toMax + CLEARANCE_GAP_EPSILON -> {
                    startCoord = toMax
                    endCoord = fromMin
                    gap = fromMin - toMax
                }

                else -> continue
            }

            fun perpCoord(perpAxis: AlignAxis): Float {
                val aMin = fromBounds.minOn(perpAxis)
                val aMax = fromBounds.maxOn(perpAxis)
                val bMin = toBounds.minOn(perpAxis)
                val bMax = toBounds.maxOn(perpAxis)
                val overlapMin = max(aMin, bMin)
                val overlapMax = min(aMax, bMax)
                return if (overlapMin <= overlapMax) {
                    (overlapMin + overlapMax) * 0.5f
                } else {
                    if (aMax < bMin) (aMax + bMin) * 0.5f else (bMax + aMin) * 0.5f
                }
            }

            val startWorld: Vec3
            val endWorld: Vec3
            val gizmoAxis: GizmoAxis
            when (axis) {
                AlignAxis.X -> {
                    val py = perpCoord(AlignAxis.Y)
                    val pz = perpCoord(AlignAxis.Z)
                    startWorld = Vec3(startCoord, py, pz)
                    endWorld = Vec3(endCoord, py, pz)
                    gizmoAxis = GizmoAxis.X
                }

                AlignAxis.Y -> {
                    val px = perpCoord(AlignAxis.X)
                    val pz = perpCoord(AlignAxis.Z)
                    startWorld = Vec3(px, startCoord, pz)
                    endWorld = Vec3(px, endCoord, pz)
                    gizmoAxis = GizmoAxis.Y
                }

                AlignAxis.Z -> {
                    val px = perpCoord(AlignAxis.X)
                    val py = perpCoord(AlignAxis.Y)
                    startWorld = Vec3(px, py, startCoord)
                    endWorld = Vec3(px, py, endCoord)
                    gizmoAxis = GizmoAxis.Z
                }
            }

            spans += WorldClearanceSpan(
                fromLocalId = fromLocalId,
                toLocalId = toLocalId,
                axis = gizmoAxis,
                gapMeters = gap,
                startWorld = startWorld,
                endWorld = endWorld,
                overlaps = false,
            )
        }
        return spans
    }

    /**
     * Projects the read-only Build Studio tape-measure gizmo state (Point A / Point B ruler,
     * multi-select face-to-face clearance spans, and optional standing avatar-height silhouette)
     * into screen space via [WorldLabelProjector.projectWorldPoint].
     *
     * Transform axis [ProjectedGizmoState.handles] are always empty in [GizmoMode.MEASURE].
     */
    fun projectMeasureGizmo(
        pointAWorld: Vec3?,
        pointBWorld: Vec3?,
        linksetBounds: List<Pair<Long, WorldAabb>>,
        selectedBaseWorld: Vec3?,
        pivotRotation: Quat,
        coordFrame: GizmoCoordFrame,
        snapEnabled: Boolean,
        showAvatarSilhouette: Boolean,
        avatarHeightMeters: Float,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        density: Float,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        hoveredHandle: GizmoHandleId? = null,
        activeHandle: GizmoHandleId? = null,
        deltaLabel: String? = null,
        referenceRotation: Quat? = null,
    ): ProjectedGizmoState {
        fun projectPt(worldPt: Vec3): WorldLabelProjector.ScreenPoint? = WorldLabelProjector.projectWorldPoint(
            worldPoint = worldPt,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = width,
            height = height,
            viewportOffsetX = viewportOffsetX,
            viewportWidth = viewportWidth,
        )

        val safeDensity = density.coerceAtLeast(1f)
        val basisRot = resolveBasisRotation(
            coordFrame = coordFrame,
            pivotRotation = pivotRotation,
            referenceRotation = referenceRotation,
        )

        // 1. Project ruler endpoints, segment, perpendicular end ticks, and frame-aware deltas.
        val projectedA = pointAWorld?.let { pt ->
            projectPt(pt)?.let { sp ->
                ProjectedMeasurePin(
                    pin = MeasurePinId.POINT_A,
                    worldPoint = pt,
                    screenX = sp.x,
                    screenY = sp.y,
                    depth = sp.depth,
                )
            }
        }
        val projectedB = pointBWorld?.let { pt ->
            projectPt(pt)?.let { sp ->
                ProjectedMeasurePin(
                    pin = MeasurePinId.POINT_B,
                    worldPoint = pt,
                    screenX = sp.x,
                    screenY = sp.y,
                    depth = sp.depth,
                )
            }
        }

        val ruler: ProjectedMeasureRuler? = if (pointAWorld != null || pointBWorld != null) {
            val hasSegment = pointAWorld != null && pointBWorld != null
            val rawDelta = if (hasSegment) pointBWorld - pointAWorld else Vec3.ZERO
            val frameDelta = if (hasSegment && coordFrame != GizmoCoordFrame.WORLD) {
                basisRot.inverse().rotate(rawDelta)
            } else {
                rawDelta
            }
            val totalMeters = if (hasSegment) {
                sqrt(rawDelta.x * rawDelta.x + rawDelta.y * rawDelta.y + rawDelta.z * rawDelta.z)
            } else {
                0f
            }
            val midScreen = when {
                hasSegment -> {
                    val midWorld = Vec3(
                        (pointAWorld.x + pointBWorld.x) * 0.5f,
                        (pointAWorld.y + pointBWorld.y) * 0.5f,
                        (pointAWorld.z + pointBWorld.z) * 0.5f,
                    )
                    val projMid = projectPt(midWorld)
                    when {
                        projMid != null -> projMid.x to projMid.y

                        projectedA != null && projectedB != null ->
                            ((projectedA.screenX + projectedB.screenX) * 0.5f) to
                                ((projectedA.screenY + projectedB.screenY) * 0.5f)

                        projectedA != null -> projectedA.screenX to projectedA.screenY

                        projectedB != null -> projectedB.screenX to projectedB.screenY

                        else -> (viewportOffsetX + viewportWidth * 0.5f) to (height * 0.5f)
                    }
                }

                projectedA != null -> projectedA.screenX to projectedA.screenY

                projectedB != null -> projectedB.screenX to projectedB.screenY

                else -> (viewportOffsetX + viewportWidth * 0.5f) to (height * 0.5f)
            }

            var tickAStart: Pair<Float, Float>? = null
            var tickAEnd: Pair<Float, Float>? = null
            var tickBStart: Pair<Float, Float>? = null
            var tickBEnd: Pair<Float, Float>? = null
            if (hasSegment && projectedA != null && projectedB != null) {
                val dx = projectedB.screenX - projectedA.screenX
                val dy = projectedB.screenY - projectedA.screenY
                val segLen = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (segLen > 1e-3f) {
                    val halfTick = MEASURE_TICK_HALF_LENGTH_DP * safeDensity
                    val nx = -dy / segLen * halfTick
                    val ny = dx / segLen * halfTick
                    tickAStart = (projectedA.screenX - nx) to (projectedA.screenY - ny)
                    tickAEnd = (projectedA.screenX + nx) to (projectedA.screenY + ny)
                    tickBStart = (projectedB.screenX - nx) to (projectedB.screenY - ny)
                    tickBEnd = (projectedB.screenX + nx) to (projectedB.screenY + ny)
                }
            }

            ProjectedMeasureRuler(
                pointA = projectedA,
                pointB = projectedB,
                hasSegment = hasSegment,
                totalMeters = totalMeters,
                deltaX = frameDelta.x,
                deltaY = frameDelta.y,
                deltaZ = frameDelta.z,
                midpointScreenX = midScreen.first,
                midpointScreenY = midScreen.second,
                endTickAStart = tickAStart,
                endTickAEnd = tickAEnd,
                endTickBStart = tickBStart,
                endTickBEnd = tickBEnd,
            )
        } else {
            null
        }

        // 2. Project multi-select face-to-face clearance spans between linkset AABBs.
        val cappedBounds = if (linksetBounds.size > MAX_CLEARANCE_LINKSETS) {
            linksetBounds.take(MAX_CLEARANCE_LINKSETS)
        } else {
            linksetBounds
        }
        val projectedSpans = ArrayList<ProjectedClearanceSpan>()
        var minZGapMeters: Float? = null
        for (i in 0 until cappedBounds.size) {
            val (fromId, fromAabb) = cappedBounds[i]
            for (j in i + 1 until cappedBounds.size) {
                val (toId, toAabb) = cappedBounds[j]
                val worldSpans = computeAabbClearanceSpans(fromId, fromAabb, toId, toAabb)
                for (span in worldSpans) {
                    if (span.axis == GizmoAxis.Z) {
                        minZGapMeters = minZGapMeters?.let { min(it, span.gapMeters) } ?: span.gapMeters
                    }
                    val startScreen = projectPt(span.startWorld) ?: continue
                    val endScreen = projectPt(span.endWorld) ?: continue
                    val midWorld = Vec3(
                        (span.startWorld.x + span.endWorld.x) * 0.5f,
                        (span.startWorld.y + span.endWorld.y) * 0.5f,
                        (span.startWorld.z + span.endWorld.z) * 0.5f,
                    )
                    val midScreen = projectPt(midWorld)
                    val mx = midScreen?.x ?: ((startScreen.x + endScreen.x) * 0.5f)
                    val my = midScreen?.y ?: ((startScreen.y + endScreen.y) * 0.5f)
                    projectedSpans += ProjectedClearanceSpan(
                        fromLocalId = span.fromLocalId,
                        toLocalId = span.toLocalId,
                        axis = span.axis,
                        gapMeters = span.gapMeters,
                        startWorld = span.startWorld,
                        endWorld = span.endWorld,
                        startScreenX = startScreen.x,
                        startScreenY = startScreen.y,
                        endScreenX = endScreen.x,
                        endScreenY = endScreen.y,
                        midpointScreenX = mx,
                        midpointScreenY = my,
                        overlaps = span.overlaps,
                    )
                }
            }
        }
        projectedSpans.sortBy { it.gapMeters }

        // 3. Project standing avatar-height clearance silhouette when enabled.
        val safeAvatarHeight = avatarHeightMeters.coerceIn(0.5f, 4.0f)
        val silhouetteAnchor = pointAWorld ?: selectedBaseWorld
        val avatarSilhouette: ProjectedAvatarSilhouette? = if (showAvatarSilhouette && silhouetteAnchor != null) {
            val measuredVertical: Float? = when {
                pointAWorld != null && pointBWorld != null && abs(pointBWorld.z - pointAWorld.z) >= MIN_VERTICAL_CLEARANCE_CHECK_METERS ->
                    abs(pointBWorld.z - pointAWorld.z)

                minZGapMeters != null && minZGapMeters >= MIN_VERTICAL_CLEARANCE_CHECK_METERS ->
                    minZGapMeters

                else -> null
            }
            val insufficient = measuredVertical != null && measuredVertical < safeAvatarHeight

            val footWorld = silhouetteAnchor
            val headWorld = silhouetteAnchor + Vec3(0f, 0f, safeAvatarHeight)
            val fwd = (pose.center - pose.eye).normalized(EPSILON, Vec3(1f, 0f, 0f))
            val camRightRaw = fwd.cross(Vec3(0f, 0f, 1f))
            val camRight = Vec3(camRightRaw.x, camRightRaw.y, 0f).normalized(EPSILON, Vec3(1f, 0f, 0f))
            val shoulderHalf = safeAvatarHeight * AVATAR_SHOULDER_RATIO * 0.5f
            val hipHalf = safeAvatarHeight * AVATAR_HIP_RATIO * 0.5f
            val shoulderCenter = silhouetteAnchor + Vec3(0f, 0f, safeAvatarHeight * AVATAR_SHOULDER_HEIGHT_RATIO)
            val hipCenter = silhouetteAnchor + Vec3(0f, 0f, safeAvatarHeight * AVATAR_HIP_HEIGHT_RATIO)

            val footSp = projectPt(footWorld)
            val headSp = projectPt(headWorld)
            val shL = projectPt(shoulderCenter - camRight * shoulderHalf)
            val shR = projectPt(shoulderCenter + camRight * shoulderHalf)
            val hipL = projectPt(hipCenter - camRight * hipHalf)
            val hipR = projectPt(hipCenter + camRight * hipHalf)

            if (footSp != null && headSp != null && shL != null && shR != null && hipL != null && hipR != null) {
                val screenHeightPx = hypot(
                    (headSp.x - footSp.x).toDouble(),
                    (headSp.y - footSp.y).toDouble(),
                ).toFloat()
                ProjectedAvatarSilhouette(
                    anchorWorld = silhouetteAnchor,
                    heightMeters = safeAvatarHeight,
                    shoulderWidthMeters = safeAvatarHeight * AVATAR_SHOULDER_RATIO,
                    footScreenX = footSp.x,
                    footScreenY = footSp.y,
                    headScreenX = headSp.x,
                    headScreenY = headSp.y,
                    shoulderLeftScreenX = shL.x,
                    shoulderLeftScreenY = shL.y,
                    shoulderRightScreenX = shR.x,
                    shoulderRightScreenY = shR.y,
                    hipLeftScreenX = hipL.x,
                    hipLeftScreenY = hipL.y,
                    hipRightScreenX = hipR.x,
                    hipRightScreenY = hipR.y,
                    screenHeightPx = screenHeightPx,
                    clearanceInsufficient = insufficient,
                    measuredVerticalClearanceMeters = measuredVertical,
                )
            } else {
                null
            }
        } else {
            null
        }

        val pivotWorld = pointAWorld ?: selectedBaseWorld ?: Vec3.ZERO
        val pivotScreenX = ruler?.midpointScreenX
            ?: projectedA?.screenX
            ?: avatarSilhouette?.footScreenX
            ?: (viewportOffsetX + viewportWidth * 0.5f)
        val pivotScreenY = ruler?.midpointScreenY
            ?: projectedA?.screenY
            ?: avatarSilhouette?.footScreenY
            ?: (height * 0.5f)

        return ProjectedGizmoState(
            active = true,
            isPoserMode = false,
            mode = GizmoMode.MEASURE,
            coordFrame = coordFrame,
            snapEnabled = snapEnabled,
            pivotWorld = pivotWorld,
            pivotScreenX = pivotScreenX,
            pivotScreenY = pivotScreenY,
            pivotBasisRot = basisRot,
            worldHandleLengthMeters = 1f,
            handles = emptyList(),
            jointPins = emptyList(),
            hoveredHandle = hoveredHandle,
            activeHandle = activeHandle,
            deltaLabel = deltaLabel,
            selectedBoneName = null,
            locked = false,
            measureState = ProjectedMeasureState(
                ruler = ruler,
                clearanceSpans = projectedSpans,
                avatarSilhouette = avatarSilhouette,
                showAvatarSilhouette = showAvatarSilhouette,
                avatarHeightMeters = safeAvatarHeight,
            ),
        )
    }

    /**
     * Intersects [ray] with the plane `(planePoint, planeNormal)` and returns the 3D hit point,
     * or `null` when the ray is parallel to the plane or hits behind the ray origin.
     */
    fun solveRayPlanePoint(
        ray: Ray3,
        planePoint: Vec3,
        planeNormal: Vec3,
    ): Vec3? {
        val n = planeNormal.normalized(EPSILON, Vec3.ZERO)
        if (n.dot(n) < EPSILON) return null
        val denom = ray.dir.dot(n)
        if (abs(denom) < 1e-4f) return null
        val t = (planePoint - ray.origin).dot(n) / denom
        if (!t.isFinite() || t <= 0f) return null
        val hit = ray.origin + ray.dir * t
        return if (hit.x.isFinite() && hit.y.isFinite() && hit.z.isFinite()) hit else null
    }

    /**
     * Computes a world-space handle length in meters that projects to approximately
     * [targetScreenPx] pixels at [pivotWorld] for the current camera.
     */
    fun computeWorldHandleLength(
        pivotWorld: Vec3,
        pose: CameraPose,
        fovDegrees: Float,
        viewportHeight: Int,
        targetScreenPx: Float,
    ): Float {
        if (viewportHeight <= 0 || targetScreenPx <= 0f) return 0.5f
        val fwd = (pose.center - pose.eye).normalized(1e-6f, Vec3(1f, 0f, 0f))
        val depth = (pivotWorld - pose.eye).dot(fwd).coerceAtLeast(0.25f)
        val tanHalfFov = tan(Math.toRadians((fovDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()
        val worldHeightAtDepth = 2f * depth * tanHalfFov
        val worldLen = worldHeightAtDepth * (targetScreenPx / viewportHeight.toFloat())
        return worldLen.coerceIn(MIN_WORLD_HANDLE_METERS, MAX_WORLD_HANDLE_METERS)
    }

    private fun resolveBasisRotation(
        coordFrame: GizmoCoordFrame,
        pivotRotation: Quat,
        referenceRotation: Quat?,
    ): Quat = when (coordFrame) {
        GizmoCoordFrame.LOCAL -> pivotRotation
        GizmoCoordFrame.REFERENCE -> referenceRotation ?: Quat.IDENTITY
        GizmoCoordFrame.WORLD -> Quat.IDENTITY
    }

    /**
     * Projects Build Studio translate arrows, rotation arcs, or scale handles at [pivotWorld]
     * in [GizmoCoordFrame.WORLD], [GizmoCoordFrame.LOCAL], or [GizmoCoordFrame.REFERENCE]
     * orientation.
     */
    fun projectBuildGizmo(
        pivotWorld: Vec3,
        pivotRotation: Quat,
        mode: GizmoMode,
        coordFrame: GizmoCoordFrame,
        snapEnabled: Boolean,
        locked: Boolean,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        density: Float,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        hoveredHandle: GizmoHandleId? = null,
        activeHandle: GizmoHandleId? = null,
        deltaLabel: String? = null,
        referenceRotation: Quat? = null,
    ): ProjectedGizmoState {
        val originScreen = WorldLabelProjector.projectWorldPoint(
            worldPoint = pivotWorld,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = width,
            height = height,
            viewportOffsetX = viewportOffsetX,
            viewportWidth = viewportWidth,
        ) ?: return ProjectedGizmoState.INACTIVE

        val safeDensity = density.coerceAtLeast(1f)
        val targetDp = if (mode == GizmoMode.ROTATE) BUILD_ROTATE_RADIUS_DP else BUILD_HANDLE_LENGTH_DP
        val worldLen = computeWorldHandleLength(
            pivotWorld = pivotWorld,
            pose = pose,
            fovDegrees = fovDegrees,
            viewportHeight = height,
            targetScreenPx = targetDp * safeDensity,
        )
        val basisRot = resolveBasisRotation(
            coordFrame = coordFrame,
            pivotRotation = pivotRotation,
            referenceRotation = referenceRotation,
        )
        val handles = buildAxisHandles(
            pivotWorld = pivotWorld,
            originScreen = originScreen,
            basisRot = basisRot,
            worldLen = worldLen,
            isRotateMode = mode == GizmoMode.ROTATE,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = width,
            height = height,
            viewportOffsetX = viewportOffsetX,
            viewportWidth = viewportWidth,
        )

        return ProjectedGizmoState(
            active = true,
            isPoserMode = false,
            mode = mode,
            coordFrame = coordFrame,
            snapEnabled = snapEnabled,
            pivotWorld = pivotWorld,
            pivotScreenX = originScreen.x,
            pivotScreenY = originScreen.y,
            pivotBasisRot = basisRot,
            worldHandleLengthMeters = worldLen,
            handles = handles,
            jointPins = emptyList(),
            hoveredHandle = hoveredHandle,
            activeHandle = activeHandle,
            deltaLabel = deltaLabel,
            selectedBoneName = null,
            locked = locked,
        )
    }

    /**
     * Projects Avatar Poser joint pins for [boneGroup] and Pitch/Yaw/Roll rotation arcs around
     * [selectedBoneName] using live transforms from [AvatarPose.jointPosition] and
     * [AvatarPose.jointRotation] transformed by the avatar's world transform.
     */
    fun projectPoserGizmo(
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        avatarPose: AvatarPose,
        boneGroup: PoseBoneGroup,
        selectedBoneName: String,
        overriddenBones: Set<String>,
        snapEnabled: Boolean,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        density: Float,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        hoveredHandle: GizmoHandleId? = null,
        activeHandle: GizmoHandleId? = null,
        deltaLabel: String? = null,
        ikMode: Boolean = false,
        groundedFeet: Set<IkLimb> = emptySet(),
    ): ProjectedGizmoState {
        val pins = ArrayList<ProjectedJointPin>(boneGroup.joints.size)
        val effectors = if (ikMode) ArrayList<ProjectedIkEffector>(IkLimb.entries.size) else emptyList()
        var selectedWorldPos: Vec3? = null
        var selectedWorldRot: Quat = avatarWorldRot
        var selectedScreen: WorldLabelProjector.ScreenPoint? = null

        for (joint in boneGroup.joints) {
            val localPos = avatarPose.jointPosition(joint.boneName)
            val worldPos = avatarWorldPos + avatarWorldRot.rotate(localPos)
            val screen = WorldLabelProjector.projectWorldPoint(
                worldPoint = worldPos,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = width,
                height = height,
                viewportOffsetX = viewportOffsetX,
                viewportWidth = viewportWidth,
            )
            val isSelected = joint.boneName == selectedBoneName
            if (isSelected) {
                selectedWorldPos = worldPos
                selectedWorldRot = avatarWorldRot * avatarPose.jointRotation(joint.boneName)
                selectedScreen = screen
            }
            if (screen != null) {
                pins += ProjectedJointPin(
                    boneName = joint.boneName,
                    displayName = joint.displayName,
                    screenX = screen.x,
                    screenY = screen.y,
                    depth = screen.depth,
                    selected = isSelected,
                    hasOverride = joint.boneName in overriddenBones,
                )
            }
        }

        if (ikMode && effectors is ArrayList<ProjectedIkEffector>) {
            for (limb in IkLimb.entries) {
                val localPos = avatarPose.jointPosition(limb.effectorBone)
                val worldPos = avatarWorldPos + avatarWorldRot.rotate(localPos)
                val screen = WorldLabelProjector.projectWorldPoint(
                    worldPoint = worldPos,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    width = width,
                    height = height,
                    viewportOffsetX = viewportOffsetX,
                    viewportWidth = viewportWidth,
                ) ?: continue
                effectors += ProjectedIkEffector(
                    limb = limb,
                    boneName = limb.effectorBone,
                    displayName = limb.displayName,
                    worldPoint = worldPos,
                    screenX = screen.x,
                    screenY = screen.y,
                    depth = screen.depth,
                    selected = selectedBoneName == limb.effectorBone ||
                        selectedBoneName == limb.midBone ||
                        selectedBoneName == limb.upperBone,
                    grounded = limb in groundedFeet,
                )
            }
        }

        if (pins.isEmpty() && effectors.isEmpty() && selectedScreen == null) {
            return ProjectedGizmoState.INACTIVE
        }

        val safeDensity = density.coerceAtLeast(1f)
        val pivotWorld = selectedWorldPos ?: avatarWorldPos
        val worldLen = computeWorldHandleLength(
            pivotWorld = pivotWorld,
            pose = pose,
            fovDegrees = fovDegrees,
            viewportHeight = height,
            targetScreenPx = POSER_ROTATE_RADIUS_DP * safeDensity,
        )
        val handles = if (selectedScreen != null && !ikMode) {
            buildAxisHandles(
                pivotWorld = pivotWorld,
                originScreen = selectedScreen,
                basisRot = selectedWorldRot,
                worldLen = worldLen,
                isRotateMode = true,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = width,
                height = height,
                viewportOffsetX = viewportOffsetX,
                viewportWidth = viewportWidth,
            )
        } else {
            emptyList()
        }

        val pivotScreenX = selectedScreen?.x ?: effectors.firstOrNull()?.screenX ?: pins.firstOrNull()?.screenX ?: 0f
        val pivotScreenY = selectedScreen?.y ?: effectors.firstOrNull()?.screenY ?: pins.firstOrNull()?.screenY ?: 0f

        return ProjectedGizmoState(
            active = true,
            isPoserMode = true,
            mode = GizmoMode.ROTATE,
            coordFrame = GizmoCoordFrame.LOCAL,
            snapEnabled = snapEnabled,
            pivotWorld = pivotWorld,
            pivotScreenX = pivotScreenX,
            pivotScreenY = pivotScreenY,
            pivotBasisRot = selectedWorldRot,
            worldHandleLengthMeters = worldLen,
            handles = handles,
            jointPins = pins,
            ikEffectors = effectors,
            poserIkMode = ikMode,
            hoveredHandle = hoveredHandle,
            activeHandle = activeHandle,
            deltaLabel = deltaLabel,
            selectedBoneName = selectedBoneName,
            locked = false,
        )
    }

    /**
     * Resolves the hit-test radius in pixels for [toolType] and screen [density].
     * Enforces `>= 48dp` for finger touches while using a tighter `22dp` radius for stylus inputs.
     */
    fun hitRadiusPx(
        toolType: Int,
        density: Float,
    ): Float {
        val safeDensity = density.coerceAtLeast(1f)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val dp = if (isStylus) STYLUS_HIT_RADIUS_DP else FINGER_HIT_RADIUS_DP
        return dp * safeDensity
    }

    /**
     * Hit-tests a screen point `(xPx, yPx)` against all active handles and joint pins in [state].
     * Returns the closest handle within [hitRadiusPx], or `null` when the pointer misses all
     * gizmo targets (allowing camera orbit/pinch/tap fall-through).
     */
    fun hitTestHandle(
        state: ProjectedGizmoState,
        xPx: Float,
        yPx: Float,
        hitRadiusPx: Float,
    ): GizmoHandleId? {
        if (!state.active || hitRadiusPx <= 0f) return null
        var bestHandle: GizmoHandleId? = null
        var bestDist = hitRadiusPx

        // In Poser IK mode, prioritize draggable 3D IK end-effector handles (wrists/ankles).
        for (effector in state.ikEffectors) {
            val d = hypot((xPx - effector.screenX).toDouble(), (yPx - effector.screenY).toDouble()).toFloat()
            if (d <= bestDist) {
                bestDist = d
                bestHandle = GizmoHandleId.IkEffector(effector.limb, effector.boneName, effector.displayName)
            }
        }
        if (bestHandle is GizmoHandleId.IkEffector) {
            return bestHandle
        }

        // In Poser mode, allow tapping another joint pin cleanly even if it sits near a rotation arc.
        for (pin in state.jointPins) {
            if (pin.selected) continue
            val d = hypot((xPx - pin.screenX).toDouble(), (yPx - pin.screenY).toDouble()).toFloat()
            if (d <= bestDist) {
                bestDist = d
                bestHandle = GizmoHandleId.JointPin(pin.boneName, pin.displayName)
            }
        }

        // In Measure mode, hit-test Point A and Point B pins using the active finger/stylus radius.
        val ruler = state.measureState?.ruler
        if (ruler != null) {
            for (pin in listOfNotNull(ruler.pointA, ruler.pointB)) {
                val d = hypot((xPx - pin.screenX).toDouble(), (yPx - pin.screenY).toDouble()).toFloat()
                if (d <= bestDist) {
                    bestDist = d
                    bestHandle = GizmoHandleId.MeasurePin(pin.pin)
                }
            }
        }

        // Test axis handles (arrow stems or rotation arc polylines).
        for (handle in state.handles) {
            val d = if (handle.arcPoints.size >= 2) {
                distanceToPolylinePx(xPx, yPx, handle.arcPoints)
            } else {
                distanceToSegmentPx(
                    px = xPx,
                    py = yPx,
                    ax = handle.originX,
                    ay = handle.originY,
                    bx = handle.tipX,
                    by = handle.tipY,
                )
            }
            if (d <= bestDist) {
                bestDist = d
                bestHandle = GizmoHandleId.Axis(handle.axis)
            }
        }

        return bestHandle
    }

    /**
     * Constructs a world-space pointer ray at pixel `(xPx, yPx)` using [WorldPicker.screenToRay],
     * matching the stereo-aware viewport bounds used for projection.
     */
    fun pointerRay(
        xPx: Float,
        yPx: Float,
        pose: CameraPose,
        fovDegrees: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        viewportOffsetX: Int = 0,
    ): Ray3 {
        val safeW = viewportWidth.coerceAtLeast(1)
        val safeH = viewportHeight.coerceAtLeast(1)
        val normX = ((xPx - viewportOffsetX) / safeW.toFloat()).coerceIn(0f, 1f)
        val normY = (yPx / safeH.toFloat()).coerceIn(0f, 1f)
        val aspect = (safeW.toFloat() / safeH.toFloat()).coerceAtLeast(0.2f)
        return WorldPicker.screenToRay(
            normX = normX,
            normY = normY,
            eye = pose.eye,
            lookAt = pose.center,
            upHint = pose.up,
            fovYDegrees = fovDegrees,
            aspect = aspect,
        )
    }

    /**
     * Solves the closest parameter `t` along the 3D axis line `L(t) = pivot + t * axisDir` to
     * pointer [ray]. Returns `null` when the ray is nearly parallel to the axis.
     */
    fun solveRayAxisParameter(
        ray: Ray3,
        pivot: Vec3,
        axisDir: Vec3,
    ): Float? {
        val d1 = axisDir.normalized(EPSILON, Vec3.ZERO)
        if (d1.dot(d1) < EPSILON) return null
        val d2 = ray.dir.normalized(EPSILON, Vec3.ZERO)
        if (d2.dot(d2) < EPSILON) return null

        val r = pivot - ray.origin
        val b = d1.dot(d2)
        val denom = 1f - b * b
        if (denom < 1e-4f) return null
        val c = d1.dot(r)
        val f = d2.dot(r)
        val t = (b * f - c) / denom
        return if (t.isFinite()) t else null
    }

    /**
     * Intersects [ray] with the rotation plane `(pivot, planeNormal)` and returns the signed angle
     * in degrees `(-180f..180f]` relative to [refTangent] around [planeNormal].
     * Returns `null` when the ray is nearly parallel to the plane or hits behind the ray origin.
     */
    fun solveRayPlaneAngleDeg(
        ray: Ray3,
        pivot: Vec3,
        planeNormal: Vec3,
        refTangent: Vec3,
    ): Float? {
        val n = planeNormal.normalized(EPSILON, Vec3.ZERO)
        if (n.dot(n) < EPSILON) return null
        val denom = ray.dir.dot(n)
        if (abs(denom) < 1e-4f) return null
        val rayT = (pivot - ray.origin).dot(n) / denom
        if (!rayT.isFinite() || rayT <= 0f) return null

        val hitPoint = ray.origin + ray.dir * rayT
        val radial = hitPoint - pivot
        // Project radial vector onto the plane orthogonal to n.
        val projected = radial - n * radial.dot(n)
        if (projected.dot(projected) < 1e-8f) return null

        val u = (refTangent - n * refTangent.dot(n)).normalized(EPSILON, Vec3.ZERO)
        if (u.dot(u) < EPSILON) return null
        val v = n.cross(u).normalized(EPSILON, Vec3.ZERO)
        if (v.dot(v) < EPSILON) return null

        val angleRad = atan2(projected.dot(v).toDouble(), projected.dot(u).toDouble())
        val angleDeg = (angleRad * 180.0 / PI).toFloat()
        return if (angleDeg.isFinite()) angleDeg else null
    }

    /**
     * Unwraps the shortest signed angular delta in degrees from [fromDeg] to [toDeg] into `(-180, 180]`.
     */
    fun shortestAngleDeltaDeg(fromDeg: Float, toDeg: Float): Float {
        var delta = (toDeg - fromDeg) % 360f
        if (delta > 180f) delta -= 360f
        if (delta <= -180f) delta += 360f
        return delta
    }

    /**
     * Computes a clamped positive scale ratio from an axis drag delta along a handle of
     * [handleLengthMeters].
     */
    fun computeScaleRatio(
        deltaMeters: Float,
        handleLengthMeters: Float,
    ): Float {
        val denom = handleLengthMeters.coerceAtLeast(MIN_WORLD_HANDLE_METERS)
        return (1f + deltaMeters / denom).coerceIn(0.05f, 16f)
    }

    /**
     * Applies scale [ratio] to the specified [axis] of [baseScale], clamping to Second Life's
     * `[0.01m, 64m]` prim dimension bounds.
     */
    fun applyAxisScale(
        baseScale: Vec3,
        axis: GizmoAxis,
        ratio: Float,
        snapStep: Float = 0f,
    ): Vec3 {
        fun scaledComponent(base: Float): Float {
            val raw = base * ratio
            val snapped = if (snapStep > 0f) quantizeSnap(raw, snapStep).value else raw
            return snapped.coerceIn(MIN_PRIM_SCALE_METERS, MAX_PRIM_SCALE_METERS)
        }
        return when (axis) {
            GizmoAxis.X -> baseScale.copy(x = scaledComponent(baseScale.x))
            GizmoAxis.Y -> baseScale.copy(y = scaledComponent(baseScale.y))
            GizmoAxis.Z -> baseScale.copy(z = scaledComponent(baseScale.z))
        }
    }

    /**
     * Quantizes [value] to the nearest multiple of [step] when `step > 0f`.
     * Returns both the quantized value and integer step index for detent detection.
     */
    fun quantizeSnap(
        value: Float,
        step: Float,
    ): GizmoSnapResult {
        if (!value.isFinite() || step <= 0f || !step.isFinite()) {
            return GizmoSnapResult(value = if (value.isFinite()) value else 0f, stepIndex = 0)
        }
        val idx = (value / step).roundToInt()
        return GizmoSnapResult(value = idx * step, stepIndex = idx)
    }

    /** Returns `true` when moving from [previous] to [current] crosses or lands on zero. */
    fun crossedZero(previous: Float, current: Float): Boolean {
        if (abs(previous) < 1e-4f) return false
        return abs(current) < 1e-4f || (previous < 0f && current > 0f) || (previous > 0f && current < 0f)
    }

    /** Returns the canonical unit vector for [axis]. */
    fun axisUnitVector(axis: GizmoAxis): Vec3 = when (axis) {
        GizmoAxis.X -> Vec3(1f, 0f, 0f)
        GizmoAxis.Y -> Vec3(0f, 1f, 0f)
        GizmoAxis.Z -> Vec3(0f, 0f, 1f)
    }

    /** Returns an orthogonal reference tangent vector for [axis] (used for rotation rings). */
    fun axisTangentVector(axis: GizmoAxis): Vec3 = when (axis) {
        GizmoAxis.X -> Vec3(0f, 1f, 0f)
        GizmoAxis.Y -> Vec3(0f, 0f, 1f)
        GizmoAxis.Z -> Vec3(1f, 0f, 0f)
    }

    private fun buildAxisHandles(
        pivotWorld: Vec3,
        originScreen: WorldLabelProjector.ScreenPoint,
        basisRot: Quat,
        worldLen: Float,
        isRotateMode: Boolean,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int,
        viewportWidth: Int,
    ): List<ProjectedAxisHandle> {
        val result = ArrayList<ProjectedAxisHandle>(3)
        for (axis in GizmoAxis.entries) {
            val worldDir = basisRot.rotate(axisUnitVector(axis)).normalized(EPSILON, axisUnitVector(axis))
            val worldTangent = basisRot.rotate(axisTangentVector(axis)).normalized(EPSILON, axisTangentVector(axis))
            if (isRotateMode) {
                val bitangent = worldDir.cross(worldTangent).normalized(EPSILON, Vec3(0f, 0f, 1f))
                val arcPts = ArrayList<Pair<Float, Float>>(ARC_SEGMENT_COUNT + 1)
                var tipX = originScreen.x
                var tipY = originScreen.y
                for (i in 0..ARC_SEGMENT_COUNT) {
                    val theta = (i.toFloat() / ARC_SEGMENT_COUNT.toFloat()) * (2.0 * PI)
                    val c = cos(theta).toFloat()
                    val s = sin(theta).toFloat()
                    val ringPoint = pivotWorld + (worldTangent * c + bitangent * s) * worldLen
                    val proj = WorldLabelProjector.projectWorldPoint(
                        worldPoint = ringPoint,
                        pose = pose,
                        fovDegrees = fovDegrees,
                        nearPlane = nearPlane,
                        farPlane = farPlane,
                        width = width,
                        height = height,
                        viewportOffsetX = viewportOffsetX,
                        viewportWidth = viewportWidth,
                    )
                    if (proj != null) {
                        arcPts += proj.x to proj.y
                        if (i == 0) {
                            tipX = proj.x
                            tipY = proj.y
                        }
                    }
                }
                if (arcPts.size >= 2) {
                    result += ProjectedAxisHandle(
                        axis = axis,
                        originX = originScreen.x,
                        originY = originScreen.y,
                        tipX = tipX,
                        tipY = tipY,
                        arcPoints = arcPts,
                        worldAxisDir = worldDir,
                        worldTangentRef = worldTangent,
                        depth = originScreen.depth,
                    )
                }
            } else {
                val tipWorld = pivotWorld + worldDir * worldLen
                val tipScreen = WorldLabelProjector.projectWorldPoint(
                    worldPoint = tipWorld,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    width = width,
                    height = height,
                    viewportOffsetX = viewportOffsetX,
                    viewportWidth = viewportWidth,
                ) ?: continue
                result += ProjectedAxisHandle(
                    axis = axis,
                    originX = originScreen.x,
                    originY = originScreen.y,
                    tipX = tipScreen.x,
                    tipY = tipScreen.y,
                    arcPoints = emptyList(),
                    worldAxisDir = worldDir,
                    worldTangentRef = worldTangent,
                    depth = tipScreen.depth,
                )
            }
        }
        return result
    }

    private data class TerrainRingProjection(
        val points: List<Pair<Float, Float>>,
        val segmentStarts: List<Int>,
        val closed: Boolean,
    )

    /**
     * Projects a terrain-conforming 3D brush ring (outer ring + inner falloff ring + center
     * crosshair) onto screen space by sampling [heightSampler] around [centerWorld].
     */
    fun projectTerrainBrushRing(
        centerWorld: Vec3,
        radiusMeters: Float,
        actionLabel: String,
        isActiveStroke: Boolean,
        isSampleMode: Boolean,
        isBlocked: Boolean,
        pressure: Float,
        lockedHeightMeters: Float?,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
        heightSampler: (Float, Float) -> Float? = { _, _ -> null },
    ): ProjectedGizmoState {
        if (width <= 0 || height <= 0 || viewportWidth <= 0) return ProjectedGizmoState.INACTIVE
        val safeRadius = radiusMeters.coerceIn(1f, 16f)
        val centerZ = (heightSampler(centerWorld.x, centerWorld.y) ?: centerWorld.z) + TERRAIN_RING_SURFACE_LIFT_METERS
        val liftedCenter = Vec3(centerWorld.x, centerWorld.y, centerZ)
        val centerScreen = WorldLabelProjector.projectWorldPoint(
            worldPoint = liftedCenter,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = width,
            height = height,
            viewportOffsetX = viewportOffsetX,
            viewportWidth = viewportWidth,
        ) ?: return ProjectedGizmoState.INACTIVE

        fun sampleRing(r: Float): TerrainRingProjection {
            val pts = ArrayList<Pair<Float, Float>>(TERRAIN_RING_SEGMENT_COUNT + 1)
            val segmentStarts = ArrayList<Int>()
            var previousWasClipped = false
            var closed = true
            for (i in 0..TERRAIN_RING_SEGMENT_COUNT) {
                val theta = (2.0 * PI * i.toDouble() / TERRAIN_RING_SEGMENT_COUNT.toDouble()).toFloat()
                val wx = centerWorld.x + cos(theta) * r
                val wy = centerWorld.y + sin(theta) * r
                val wz = (heightSampler(wx, wy) ?: centerWorld.z) + TERRAIN_RING_SURFACE_LIFT_METERS
                val projected = WorldLabelProjector.projectWorldPoint(
                    worldPoint = Vec3(wx, wy, wz),
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    width = width,
                    height = height,
                    viewportOffsetX = viewportOffsetX,
                    viewportWidth = viewportWidth,
                )
                if (projected == null) {
                    previousWasClipped = true
                    closed = false
                } else {
                    if (previousWasClipped && pts.isNotEmpty()) {
                        segmentStarts += pts.size
                    }
                    pts += projected.x to projected.y
                    previousWasClipped = false
                }
            }
            return TerrainRingProjection(pts, segmentStarts, closed)
        }

        val outerRing = sampleRing(safeRadius)
        val innerRing = sampleRing(safeRadius * 0.55f)
        val brush = ProjectedTerrainBrushRing(
            centerWorld = centerWorld,
            centerScreenX = centerScreen.x,
            centerScreenY = centerScreen.y,
            radiusMeters = safeRadius,
            outerRingPoints = outerRing.points,
            innerRingPoints = innerRing.points,
            actionLabel = actionLabel,
            isActiveStroke = isActiveStroke,
            isSampleMode = isSampleMode,
            isBlocked = isBlocked,
            pressure = pressure.coerceIn(0f, 1f),
            lockedHeightMeters = lockedHeightMeters,
            outerRingSegmentStarts = outerRing.segmentStarts,
            innerRingSegmentStarts = innerRing.segmentStarts,
            outerRingClosed = outerRing.closed,
            innerRingClosed = innerRing.closed,
        )
        return ProjectedGizmoState(
            active = true,
            pivotWorld = centerWorld,
            pivotScreenX = centerScreen.x,
            pivotScreenY = centerScreen.y,
            locked = isBlocked,
            terrainBrush = brush,
        )
    }

    private val OBB_EDGE_INDICES: Array<IntArray> = arrayOf(
        intArrayOf(0, 1),
        intArrayOf(1, 3),
        intArrayOf(3, 2),
        intArrayOf(2, 0),
        intArrayOf(4, 5),
        intArrayOf(5, 7),
        intArrayOf(7, 6),
        intArrayOf(6, 4),
        intArrayOf(0, 4),
        intArrayOf(1, 5),
        intArrayOf(2, 6),
        intArrayOf(3, 7),
    )

    private val ORTHOGONAL_RING_BASES: Array<Pair<Vec3, Vec3>> = arrayOf(
        Vec3(1f, 0f, 0f) to Vec3(0f, 1f, 0f),
        Vec3(1f, 0f, 0f) to Vec3(0f, 0f, 1f),
        Vec3(0f, 1f, 0f) to Vec3(0f, 0f, 1f),
    )

    private data class ClippedSegment(
        val start: Vec3,
        val end: Vec3,
        val startClipped: Boolean,
        val endClipped: Boolean,
    )

    private fun clipWorldSegmentToNearPlane(
        a: Vec3,
        b: Vec3,
        pose: CameraPose,
        nearPlane: Float,
    ): ClippedSegment? {
        val fwd = (pose.center - pose.eye).normalized(EPSILON, Vec3(1f, 0f, 0f))
        val clipNear = max(nearPlane, 0.05f) + 1e-3f
        val depthA = (a - pose.eye).dot(fwd)
        val depthB = (b - pose.eye).dot(fwd)
        if (!depthA.isFinite() || !depthB.isFinite()) return null
        if (depthA < clipNear && depthB < clipNear) return null
        if (depthA >= clipNear && depthB >= clipNear) {
            return ClippedSegment(start = a, end = b, startClipped = false, endClipped = false)
        }
        val denom = depthB - depthA
        if (abs(denom) < EPSILON) return null
        val t = ((clipNear - depthA) / denom).coerceIn(0f, 1f)
        val clipped = a + (b - a) * t
        return if (depthA < clipNear) {
            ClippedSegment(start = clipped, end = b, startClipped = true, endClipped = false)
        } else {
            ClippedSegment(start = a, end = clipped, startClipped = false, endClipped = true)
        }
    }

    /**
     * Projects three orthogonal wireframe great-circle rings (XY, XZ, YZ) representing [light]'s
     * [LightParams.radius] around [centerWorld], splitting contours cleanly whenever points cross
     * the camera near plane. Returns `null` when the radius is zero/non-finite or no ring points
     * are visible in front of the camera.
     */
    fun projectLightRadiusSphere(
        localId: Long,
        centerWorld: Vec3,
        light: LightParams,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): ProjectedLightRadiusSphere? {
        if (width <= 0 || height <= 0 || viewportWidth <= 0) return null
        if (!centerWorld.x.isFinite() || !centerWorld.y.isFinite() || !centerWorld.z.isFinite()) return null
        val rawRadius = light.radius
        if (!rawRadius.isFinite() || rawRadius < MIN_LIGHT_RADIUS_METERS) return null
        val radius = rawRadius.coerceAtMost(LIGHT_MAX_RADIUS)

        fun projectPt(worldPt: Vec3): WorldLabelProjector.ScreenPoint? = WorldLabelProjector.projectWorldPoint(
            worldPoint = worldPt,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = width,
            height = height,
            viewportOffsetX = viewportOffsetX,
            viewportWidth = viewportWidth,
        )

        val rings = ArrayList<ProjectedRingContour>(3)
        var bestLabelX: Float? = null
        var bestLabelY: Float? = null
        var bestLabelScore = Float.POSITIVE_INFINITY
        val minVpX = viewportOffsetX.toFloat()
        val maxVpX = (viewportOffsetX + viewportWidth).toFloat()
        val maxVpY = height.toFloat()

        for ((uAxis, vAxis) in ORTHOGONAL_RING_BASES) {
            val worldPts = Array(LIGHT_RADIUS_RING_SEGMENTS + 1) { idx ->
                val step = if (idx == LIGHT_RADIUS_RING_SEGMENTS) 0 else idx
                val theta = (2.0 * PI * step.toDouble() / LIGHT_RADIUS_RING_SEGMENTS.toDouble())
                val c = cos(theta).toFloat()
                val s = sin(theta).toFloat()
                centerWorld + (uAxis * c + vAxis * s) * radius
            }

            val pts = ArrayList<Pair<Float, Float>>(LIGHT_RADIUS_RING_SEGMENTS + 2)
            val segmentStarts = ArrayList<Int>()
            var closed = true
            var startNewContour = false

            for (i in 0 until LIGHT_RADIUS_RING_SEGMENTS) {
                val clipped = clipWorldSegmentToNearPlane(
                    a = worldPts[i],
                    b = worldPts[i + 1],
                    pose = pose,
                    nearPlane = nearPlane,
                )
                if (clipped == null) {
                    closed = false
                    startNewContour = true
                    continue
                }
                val p0 = projectPt(clipped.start)
                val p1 = projectPt(clipped.end)
                if (p0 == null || p1 == null) {
                    closed = false
                    startNewContour = true
                    continue
                }
                if (clipped.startClipped || clipped.endClipped) {
                    closed = false
                }
                if (pts.isEmpty()) {
                    pts += p0.x to p0.y
                    pts += p1.x to p1.y
                } else if (startNewContour || clipped.startClipped) {
                    segmentStarts += pts.size
                    pts += p0.x to p0.y
                    pts += p1.x to p1.y
                } else {
                    pts += p1.x to p1.y
                }
                startNewContour = clipped.endClipped

                for (pt in arrayOf(p0, p1)) {
                    if (pt.x in minVpX..maxVpX && pt.y in 0f..maxVpY) {
                        val score = pt.y - 0.35f * pt.x
                        if (score < bestLabelScore) {
                            bestLabelScore = score
                            bestLabelX = pt.x
                            bestLabelY = pt.y
                        }
                    }
                }
            }

            if (pts.size >= 2) {
                rings += ProjectedRingContour(
                    points = pts,
                    segmentStarts = segmentStarts,
                    closed = closed && segmentStarts.isEmpty(),
                )
            }
        }

        if (rings.isEmpty()) return null
        val fallbackPt = rings.first().points.first()
        return ProjectedLightRadiusSphere(
            localId = localId,
            centerWorld = centerWorld,
            radiusMeters = radius,
            colorR = if (light.colorR.isFinite()) light.colorR.coerceIn(0f, 1f) else 1f,
            colorG = if (light.colorG.isFinite()) light.colorG.coerceIn(0f, 1f) else 1f,
            colorB = if (light.colorB.isFinite()) light.colorB.coerceIn(0f, 1f) else 1f,
            intensity = if (light.intensity.isFinite()) light.intensity.coerceIn(0f, 1f) else 1f,
            rings = rings,
            labelScreenX = bestLabelX ?: fallbackPt.first,
            labelScreenY = bestLabelY ?: fallbackPt.second,
        )
    }

    /**
     * Projects the 12 wireframe edges of a selected object's oriented bounding box
     * (`centerWorld`, `rotation`, `scale`) into screen space with camera near-plane clipping.
     * Returns `null` when the box is degenerate or completely behind the camera.
     */
    fun projectHiddenSelectionOutline(
        localId: Long,
        centerWorld: Vec3,
        rotation: Quat,
        scale: Vec3,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): ProjectedHiddenSelectionOutline? {
        if (width <= 0 || height <= 0 || viewportWidth <= 0) return null
        if (!centerWorld.x.isFinite() || !centerWorld.y.isFinite() || !centerWorld.z.isFinite()) return null
        if (!scale.x.isFinite() || !scale.y.isFinite() || !scale.z.isFinite()) return null
        val hx = abs(scale.x) * 0.5f
        val hy = abs(scale.y) * 0.5f
        val hz = abs(scale.z) * 0.5f
        if (hx < 1e-4f && hy < 1e-4f && hz < 1e-4f) return null

        val corners = arrayOf(
            centerWorld + rotation.rotate(Vec3(-hx, -hy, -hz)),
            centerWorld + rotation.rotate(Vec3(hx, -hy, -hz)),
            centerWorld + rotation.rotate(Vec3(-hx, hy, -hz)),
            centerWorld + rotation.rotate(Vec3(hx, hy, -hz)),
            centerWorld + rotation.rotate(Vec3(-hx, -hy, hz)),
            centerWorld + rotation.rotate(Vec3(hx, -hy, hz)),
            centerWorld + rotation.rotate(Vec3(-hx, hy, hz)),
            centerWorld + rotation.rotate(Vec3(hx, hy, hz)),
        )

        val edges = ArrayList<ProjectedWireframeEdge>(12)
        for (pair in OBB_EDGE_INDICES) {
            val clipped = clipWorldSegmentToNearPlane(
                a = corners[pair[0]],
                b = corners[pair[1]],
                pose = pose,
                nearPlane = nearPlane,
            ) ?: continue
            val p0 = WorldLabelProjector.projectWorldPoint(
                worldPoint = clipped.start,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = width,
                height = height,
                viewportOffsetX = viewportOffsetX,
                viewportWidth = viewportWidth,
            ) ?: continue
            val p1 = WorldLabelProjector.projectWorldPoint(
                worldPoint = clipped.end,
                pose = pose,
                fovDegrees = fovDegrees,
                nearPlane = nearPlane,
                farPlane = farPlane,
                width = width,
                height = height,
                viewportOffsetX = viewportOffsetX,
                viewportWidth = viewportWidth,
            ) ?: continue
            edges += ProjectedWireframeEdge(
                startX = p0.x,
                startY = p0.y,
                endX = p1.x,
                endY = p1.y,
            )
        }
        if (edges.isEmpty()) return null
        return ProjectedHiddenSelectionOutline(localId = localId, edges = edges)
    }

    /**
     * Projects the 12 world-axis-aligned wireframe edges of an `llSetSoundRadius` outer cube
     * (`±radiusMeters`) and inner 90% fade-start cube (`±radiusMeters * 0.9`) around [centerWorld]
     * with camera near-plane clipping. Matches `SpatialAudio.spatialize` cube half-width rolloff.
     */
    fun projectSoundRadiusBounds(
        localId: Long,
        centerWorld: Vec3,
        radiusMeters: Float,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): ProjectedSoundRadiusBounds? {
        if (width <= 0 || height <= 0 || viewportWidth <= 0) return null
        if (!centerWorld.x.isFinite() || !centerWorld.y.isFinite() || !centerWorld.z.isFinite()) return null
        if (!radiusMeters.isFinite() || radiusMeters < MIN_SOUND_RADIUS_METERS) return null
        val radius = radiusMeters.coerceAtMost(MAX_SOUND_RADIUS_METERS)
        val innerRadius = radius * SOUND_FADE_INNER_RATIO

        fun projectCubeEdges(halfWidth: Float): List<ProjectedWireframeEdge> {
            val corners = arrayOf(
                Vec3(centerWorld.x - halfWidth, centerWorld.y - halfWidth, centerWorld.z - halfWidth),
                Vec3(centerWorld.x + halfWidth, centerWorld.y - halfWidth, centerWorld.z - halfWidth),
                Vec3(centerWorld.x - halfWidth, centerWorld.y + halfWidth, centerWorld.z - halfWidth),
                Vec3(centerWorld.x + halfWidth, centerWorld.y + halfWidth, centerWorld.z - halfWidth),
                Vec3(centerWorld.x - halfWidth, centerWorld.y - halfWidth, centerWorld.z + halfWidth),
                Vec3(centerWorld.x + halfWidth, centerWorld.y - halfWidth, centerWorld.z + halfWidth),
                Vec3(centerWorld.x - halfWidth, centerWorld.y + halfWidth, centerWorld.z + halfWidth),
                Vec3(centerWorld.x + halfWidth, centerWorld.y + halfWidth, centerWorld.z + halfWidth),
            )
            val result = ArrayList<ProjectedWireframeEdge>(12)
            for (pair in OBB_EDGE_INDICES) {
                val clipped = clipWorldSegmentToNearPlane(
                    a = corners[pair[0]],
                    b = corners[pair[1]],
                    pose = pose,
                    nearPlane = nearPlane,
                ) ?: continue
                val p0 = WorldLabelProjector.projectWorldPoint(
                    worldPoint = clipped.start,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    width = width,
                    height = height,
                    viewportOffsetX = viewportOffsetX,
                    viewportWidth = viewportWidth,
                ) ?: continue
                val p1 = WorldLabelProjector.projectWorldPoint(
                    worldPoint = clipped.end,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    width = width,
                    height = height,
                    viewportOffsetX = viewportOffsetX,
                    viewportWidth = viewportWidth,
                ) ?: continue
                result += ProjectedWireframeEdge(p0.x, p0.y, p1.x, p1.y)
            }
            return result
        }

        val outerEdges = projectCubeEdges(radius)
        if (outerEdges.isEmpty()) return null
        val innerEdges = projectCubeEdges(innerRadius)

        val minVpX = viewportOffsetX.toFloat()
        val maxVpX = (viewportOffsetX + viewportWidth).toFloat()
        val maxVpY = height.toFloat()
        var bestLabelX: Float? = null
        var bestLabelY: Float? = null
        var bestLabelScore = Float.POSITIVE_INFINITY
        for (edge in outerEdges) {
            for ((px, py) in arrayOf(edge.startX to edge.startY, edge.endX to edge.endY)) {
                if (px in minVpX..maxVpX && py in 0f..maxVpY) {
                    val score = py - 0.35f * px
                    if (score < bestLabelScore) {
                        bestLabelScore = score
                        bestLabelX = px
                        bestLabelY = py
                    }
                }
            }
        }
        val fallbackEdge = outerEdges.first()
        return ProjectedSoundRadiusBounds(
            localId = localId,
            centerWorld = centerWorld,
            radiusMeters = radius,
            outerCubeEdges = outerEdges,
            innerFadeCubeEdges = innerEdges,
            labelScreenX = bestLabelX ?: fallbackEdge.startX,
            labelScreenY = bestLabelY ?: fallbackEdge.startY,
        )
    }

    private fun distanceToPolylinePx(
        px: Float,
        py: Float,
        points: List<Pair<Float, Float>>,
    ): Float {
        var minDist = Float.POSITIVE_INFINITY
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val d = distanceToSegmentPx(px, py, a.first, a.second, b.first, b.second)
            if (d < minDist) minDist = d
        }
        return minDist
    }

    private fun distanceToSegmentPx(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq < 1e-6f) {
            return hypot((px - ax).toDouble(), (py - ay).toDouble()).toFloat()
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cy = ay + t * aby
        val dx = px - cx
        val dy = py - cy
        return sqrt(dx * dx + dy * dy)
    }
}
