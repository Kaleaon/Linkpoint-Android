package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import kotlin.math.abs
import kotlin.math.hypot

/** Screen-space projection of one editable mesh vertex handle. */
data class ProjectedSubObjectVertex(
    val id: Int,
    val screenX: Float,
    val screenY: Float,
    val depth: Float,
    val selected: Boolean,
)

/** Screen-space projection of one editable mesh triangle edge. */
data class ProjectedSubObjectEdge(
    val id: Int,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val depth: Float,
    val selected: Boolean,
)

/** Screen-space projection of one editable mesh triangle. */
data class ProjectedSubObjectTriangle(
    val id: Int,
    val ax: Float,
    val ay: Float,
    val bx: Float,
    val by: Float,
    val cx: Float,
    val cy: Float,
    val depth: Float,
    val selected: Boolean,
)

/** Screen-space wireframe, vertex, and selection overlay state for an active [EditableStudioMesh]. */
data class ProjectedSubObjectOverlay(
    val localId: Long? = null,
    val mode: SubObjectEditMode = SubObjectEditMode.VERTEX,
    val vertices: List<ProjectedSubObjectVertex> = emptyList(),
    val edges: List<ProjectedSubObjectEdge> = emptyList(),
    val triangles: List<ProjectedSubObjectTriangle> = emptyList(),
) {
    val isActive: Boolean
        get() = localId != null

    companion object {
        val INACTIVE = ProjectedSubObjectOverlay()
    }
}

/**
 * Pure-Kotlin screen-space projector and tap-picker for [EditableStudioMesh] vertices, edges, and
 * triangles in Offline Build Studio.
 */
object SubObjectMeshProjector {
    /** Generous 48dp diameter touch radius for vertex picking on compact phones. */
    const val DEFAULT_VERTEX_HIT_RADIUS_DP: Float = 24f

    /** Generous 40dp touch corridor for edge and sliver-triangle picking on compact phones. */
    const val DEFAULT_EDGE_HIT_RADIUS_DP: Float = 20f

    private const val DEPTH_TIE_BAND_DP: Float = 4f
    private const val MIN_SCALE_COMPONENT: Float = 1e-6f

    /** Transform an object-local mesh vertex into Second Life Z-up world coordinates. */
    fun localToWorld(
        localPoint: Vec3,
        worldPos: Vec3,
        worldRot: Quat,
        scale: Vec3,
    ): Vec3 {
        val scaled = Vec3(
            localPoint.x * scale.x,
            localPoint.y * scale.y,
            localPoint.z * scale.z,
        )
        return worldPos + worldRot.rotate(scaled)
    }

    /** Convert a world-space translation delta into the prim's object-local mesh space. */
    fun worldDeltaToLocal(
        worldDelta: Vec3,
        worldRot: Quat,
        scale: Vec3,
    ): Vec3 {
        val unrotated = worldRot.inverse().rotate(worldDelta)
        val lx = if (abs(scale.x) >= MIN_SCALE_COMPONENT) unrotated.x / scale.x else 0f
        val ly = if (abs(scale.y) >= MIN_SCALE_COMPONENT) unrotated.y / scale.y else 0f
        val lz = if (abs(scale.z) >= MIN_SCALE_COMPONENT) unrotated.z / scale.z else 0f
        return Vec3(
            if (lx.isFinite()) lx else 0f,
            if (ly.isFinite()) ly else 0f,
            if (lz.isFinite()) lz else 0f,
        )
    }

    fun project(
        localId: Long,
        mesh: EditableStudioMesh,
        worldPos: Vec3,
        worldRot: Quat,
        scale: Vec3,
        mode: SubObjectEditMode,
        selectedIds: Set<Int>,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        width: Int,
        height: Int,
        viewportOffsetX: Int = 0,
        viewportWidth: Int = width,
    ): ProjectedSubObjectOverlay {
        if (width <= 0 || height <= 0 || mesh.vertexCount == 0) {
            return ProjectedSubObjectOverlay.INACTIVE
        }
        val selectedVertices = mesh.vertexIdsForSelection(mode, selectedIds)
        val projectedPoints = arrayOfNulls<WorldLabelProjector.ScreenPoint>(mesh.vertexCount)
        val vertices = ArrayList<ProjectedSubObjectVertex>(mesh.vertexCount)
        for (id in 0 until mesh.vertexCount) {
            val worldPt = localToWorld(mesh.vertexPosition(id), worldPos, worldRot, scale)
            val sp = WorldLabelProjector.projectWorldPoint(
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
            projectedPoints[id] = sp
            if (sp != null) {
                vertices += ProjectedSubObjectVertex(
                    id = id,
                    screenX = sp.x,
                    screenY = sp.y,
                    depth = sp.depth,
                    selected = id in selectedVertices,
                )
            }
        }

        val edges = ArrayList<ProjectedSubObjectEdge>(mesh.edgeCount)
        for (id in 0 until mesh.edgeCount) {
            val edge = mesh.edge(id)
            val p1 = projectedPoints[edge.first] ?: continue
            val p2 = projectedPoints[edge.second] ?: continue
            edges += ProjectedSubObjectEdge(
                id = id,
                x1 = p1.x,
                y1 = p1.y,
                x2 = p2.x,
                y2 = p2.y,
                depth = (p1.depth + p2.depth) * 0.5f,
                selected = mode == SubObjectEditMode.EDGE && id in selectedIds,
            )
        }

        val triangles = ArrayList<ProjectedSubObjectTriangle>(mesh.triangleCount)
        for (id in 0 until mesh.triangleCount) {
            val tri = mesh.triangle(id)
            val pa = projectedPoints[tri.a] ?: continue
            val pb = projectedPoints[tri.b] ?: continue
            val pc = projectedPoints[tri.c] ?: continue
            triangles += ProjectedSubObjectTriangle(
                id = id,
                ax = pa.x,
                ay = pa.y,
                bx = pb.x,
                by = pb.y,
                cx = pc.x,
                cy = pc.y,
                depth = (pa.depth + pb.depth + pc.depth) / 3f,
                selected = mode == SubObjectEditMode.TRIANGLE && id in selectedIds,
            )
        }

        return ProjectedSubObjectOverlay(
            localId = localId,
            mode = mode,
            vertices = vertices,
            edges = edges,
            triangles = triangles,
        )
    }

    /** Pick the nearest vertex, edge, or triangle in [overlay] at pixel coordinates `(xPx, yPx)`. */
    fun pickElement(
        overlay: ProjectedSubObjectOverlay,
        xPx: Float,
        yPx: Float,
        density: Float = 2f,
    ): Int? {
        if (!overlay.isActive || !xPx.isFinite() || !yPx.isFinite()) return null
        val safeDensity = density.coerceAtLeast(1f)
        val tieBandPx = DEPTH_TIE_BAND_DP * safeDensity
        return when (overlay.mode) {
            SubObjectEditMode.VERTEX -> pickVertex(overlay.vertices, xPx, yPx, DEFAULT_VERTEX_HIT_RADIUS_DP * safeDensity, tieBandPx)
            SubObjectEditMode.EDGE -> pickEdge(overlay.edges, xPx, yPx, DEFAULT_EDGE_HIT_RADIUS_DP * safeDensity, tieBandPx)
            SubObjectEditMode.TRIANGLE -> pickTriangle(overlay.triangles, xPx, yPx, DEFAULT_EDGE_HIT_RADIUS_DP * safeDensity)
        }
    }

    private fun pickVertex(
        vertices: List<ProjectedSubObjectVertex>,
        xPx: Float,
        yPx: Float,
        maxRadiusPx: Float,
        tieBandPx: Float,
    ): Int? {
        var bestId: Int? = null
        var bestDist = Float.POSITIVE_INFINITY
        var bestDepth = Float.POSITIVE_INFINITY
        for (v in vertices) {
            val dist = hypot(xPx - v.screenX, yPx - v.screenY)
            if (dist > maxRadiusPx) continue
            val clearlyCloser = dist + tieBandPx < bestDist
            val withinTieBandAndNearer = abs(dist - bestDist) <= tieBandPx && v.depth < bestDepth
            if (bestId == null || clearlyCloser || withinTieBandAndNearer) {
                bestId = v.id
                bestDist = dist
                bestDepth = v.depth
            }
        }
        return bestId
    }

    private fun pickEdge(
        edges: List<ProjectedSubObjectEdge>,
        xPx: Float,
        yPx: Float,
        maxRadiusPx: Float,
        tieBandPx: Float,
    ): Int? {
        var bestId: Int? = null
        var bestDist = Float.POSITIVE_INFINITY
        var bestDepth = Float.POSITIVE_INFINITY
        for (e in edges) {
            val dist = pointToSegmentDistance(xPx, yPx, e.x1, e.y1, e.x2, e.y2)
            if (dist > maxRadiusPx) continue
            val clearlyCloser = dist + tieBandPx < bestDist
            val withinTieBandAndNearer = abs(dist - bestDist) <= tieBandPx && e.depth < bestDepth
            if (bestId == null || clearlyCloser || withinTieBandAndNearer) {
                bestId = e.id
                bestDist = dist
                bestDepth = e.depth
            }
        }
        return bestId
    }

    private fun pickTriangle(
        triangles: List<ProjectedSubObjectTriangle>,
        xPx: Float,
        yPx: Float,
        fallbackRadiusPx: Float,
    ): Int? {
        var bestInsideId: Int? = null
        var bestInsideDepth = Float.POSITIVE_INFINITY
        var bestFallbackId: Int? = null
        var bestFallbackDist = Float.POSITIVE_INFINITY
        var bestFallbackDepth = Float.POSITIVE_INFINITY
        for (t in triangles) {
            if (pointInTriangle(xPx, yPx, t.ax, t.ay, t.bx, t.by, t.cx, t.cy)) {
                if (bestInsideId == null || t.depth < bestInsideDepth) {
                    bestInsideId = t.id
                    bestInsideDepth = t.depth
                }
            } else {
                val cx = (t.ax + t.bx + t.cx) / 3f
                val cy = (t.ay + t.by + t.cy) / 3f
                val dist = hypot(xPx - cx, yPx - cy)
                if (dist <= fallbackRadiusPx && (bestFallbackId == null || dist < bestFallbackDist || (dist == bestFallbackDist && t.depth < bestFallbackDepth))) {
                    bestFallbackId = t.id
                    bestFallbackDist = dist
                    bestFallbackDepth = t.depth
                }
            }
        }
        return bestInsideId ?: bestFallbackId
    }

    private fun pointToSegmentDistance(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        val projX = x1 + t * dx
        val projY = y1 + t * dy
        return hypot(px - projX, py - projY)
    }

    private fun pointInTriangle(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        cx: Float,
        cy: Float,
    ): Boolean {
        val d1 = sign2d(px, py, ax, ay, bx, by)
        val d2 = sign2d(px, py, bx, by, cx, cy)
        val d3 = sign2d(px, py, cx, cy, ax, ay)
        val hasNeg = (d1 < 0f) || (d2 < 0f) || (d3 < 0f)
        val hasPos = (d1 > 0f) || (d2 > 0f) || (d3 > 0f)
        return !(hasNeg && hasPos)
    }

    private fun sign2d(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ): Float = (px - x2) * (y1 - y2) - (x1 - x2) * (py - y2)
}
