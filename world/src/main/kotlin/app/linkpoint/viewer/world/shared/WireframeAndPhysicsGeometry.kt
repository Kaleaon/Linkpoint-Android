package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.computeSmoothNormals
import java.util.UUID
import kotlin.math.sqrt

/**
 * Pure-Kotlin triangle-to-edge (`LINES`) index builder for lazy wireframe rendering on both
 * Filament (`RenderableManager.PrimitiveType.LINES`) and OpenGL ES (`GLES20.GL_LINES`).
 */
object WireframeEdgeIndexBuilder {
    /**
     * Converts a triangle list ([triangleIndices], length multiple of 3) into deduplicated
     * `LINES` index pairs (`2` vertex indices per unique undirected edge).
     * Degenerate triangles (repeated vertices) and out-of-bounds indices (when [vertexCount] > 0)
     * are skipped safely.
     */
    fun buildLineIndices(
        triangleIndices: IntArray,
        vertexCount: Int = 0,
    ): IntArray {
        val triCount = triangleIndices.size / 3
        if (triCount <= 0) return IntArray(0)

        // Each triangle has up to 3 edges; in a closed manifold most edges are shared by 2 triangles.
        val seenEdges = HashSet<Long>(maxOf(16, (triCount * 3) / 2))
        val out = IntArray(triCount * 6)
        var outCount = 0

        fun addEdge(a: Int, b: Int) {
            if (a == b) return
            val lo = if (a < b) a else b
            val hi = if (a < b) b else a
            val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
            if (seenEdges.add(key)) {
                out[outCount++] = lo
                out[outCount++] = hi
            }
        }

        var t = 0
        val limit = triCount * 3
        while (t < limit) {
            val i0 = triangleIndices[t]
            val i1 = triangleIndices[t + 1]
            val i2 = triangleIndices[t + 2]
            t += 3
            if (i0 < 0 || i1 < 0 || i2 < 0) continue
            if (vertexCount > 0 && (i0 >= vertexCount || i1 >= vertexCount || i2 >= vertexCount)) continue
            if (i0 == i1 || i1 == i2 || i2 == i0) continue
            addEdge(i0, i1)
            addEdge(i1, i2)
            addEdge(i2, i0)
        }
        return if (outCount == out.size) out else out.copyOf(outCount)
    }

    /** Builds a unit cube `[-0.5, 0.5]^3` [MeshFace] used as fallback collision hull geometry. */
    fun buildUnitBoxFace(): MeshFace {
        val pos = floatArrayOf(
            -0.5f, -0.5f, -0.5f,
            0.5f, -0.5f, -0.5f,
            0.5f, 0.5f, -0.5f,
            -0.5f, 0.5f, -0.5f,
            -0.5f, -0.5f, 0.5f,
            0.5f, -0.5f, 0.5f,
            0.5f, 0.5f, 0.5f,
            -0.5f, 0.5f, 0.5f,
        )
        val idx = intArrayOf(
            0, 2, 1, 0, 3, 2,
            4, 5, 6, 4, 6, 7,
            0, 1, 5, 0, 5, 4,
            2, 3, 7, 2, 7, 6,
            1, 2, 6, 1, 6, 5,
            3, 0, 4, 3, 4, 7,
        )
        return MeshFace(
            faceIndex = 0,
            positions = pos,
            normals = computeSmoothNormals(pos, idx),
            uvs = FloatArray(16),
            indices = idx,
        )
    }
}

/**
 * Color-coding palette for the Physics Shapes overlay, matching Second Life
 * `LLPipeline::renderPhysicsDisplay()` and Linkpoint's approved UI legend.
 */
object PhysicsShapeOverlayPalette {
    data class ColorRgba(
        val r: Float,
        val g: Float,
        val b: Float,
        val a: Float,
    )

    // Prim (#38BDF8 cyan)
    private const val PRIM_R = 0.22f
    private const val PRIM_G = 0.74f
    private const val PRIM_B = 0.97f

    // Convex Hull (#0566D9 blue)
    private const val CONVEX_R = 0.02f
    private const val CONVEX_G = 0.40f
    private const val CONVEX_B = 0.85f

    // None / Phantom (#BDA2FF violet)
    private const val NONE_R = 0.74f
    private const val NONE_G = 0.64f
    private const val NONE_B = 1.00f

    fun fillColor(physicsShapeType: Int, opacity: Float): ColorRgba {
        val alpha = opacity.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
        )
        return when (physicsShapeType) {
            ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL -> ColorRgba(CONVEX_R, CONVEX_G, CONVEX_B, alpha)
            ObjectPhysicsData.PHYSICS_SHAPE_NONE -> ColorRgba(NONE_R, NONE_G, NONE_B, alpha)
            else -> ColorRgba(PRIM_R, PRIM_G, PRIM_B, alpha)
        }
    }

    fun wireColor(physicsShapeType: Int, opacity: Float): ColorRgba {
        val alpha = (opacity + 0.45f).coerceIn(0.65f, 1.0f)
        return when (physicsShapeType) {
            ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL -> ColorRgba(
                (CONVEX_R + 0.28f).coerceAtMost(1f),
                (CONVEX_G + 0.28f).coerceAtMost(1f),
                (CONVEX_B + 0.15f).coerceAtMost(1f),
                alpha,
            )

            ObjectPhysicsData.PHYSICS_SHAPE_NONE -> ColorRgba(
                (NONE_R + 0.12f).coerceAtMost(1f),
                (NONE_G + 0.12f).coerceAtMost(1f),
                1f,
                alpha,
            )

            else -> ColorRgba(
                (PRIM_R + 0.20f).coerceAtMost(1f),
                (PRIM_G + 0.18f).coerceAtMost(1f),
                1f,
                alpha,
            )
        }
    }

    /** Bit 0x00000400 in ObjectUpdate `UpdateFlags` (`FLAGS_PHANTOM`). */
    private const val FLAG_PHANTOM: Long = 0x00000400L

    /** Extracts the mesh asset UUID when [obj] is a mesh prim (`SculptKind.MESH`). */
    fun meshAssetIdOf(obj: SimObject): UUID? = obj.sculpt?.takeIf { it.kind == SculptKind.MESH }?.assetId

    /** Resolves effective physics shape type for a [SimObject] (defaults to PRIM or NONE if phantom). */
    fun resolveShapeType(obj: SimObject): Int {
        obj.physicsData?.let { return it.physicsShapeType }
        if ((obj.updateFlags and FLAG_PHANTOM) != 0L) {
            return ObjectPhysicsData.PHYSICS_SHAPE_NONE
        }
        return if (meshAssetIdOf(obj) != null) {
            ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL
        } else {
            ObjectPhysicsData.PHYSICS_SHAPE_PRIM
        }
    }
}

/** Snapshot of a single in-world object eligible for Physics Shapes overlay rendering. */
data class PhysicsOverlayTarget(
    val localId: Long,
    val fullId: UUID?,
    val worldPos: Vec3,
    val worldRot: Quat,
    val scale: Vec3,
    val physicsShapeType: Int,
    val meshAssetId: UUID?,
    val distanceSq: Float,
)

/** Collection result for one frame of Physics Shapes overlay evaluation. */
data class PhysicsOverlayFramePlan(
    val targets: List<PhysicsOverlayTarget>,
    val missingPhysicsDataIds: List<UUID>,
)

/**
 * Selects visible in-world prims and meshes within [maxRangeMeters] for the Physics Shapes overlay,
 * sorted nearest-first and capped to [maxObjects] for mobile GPU headroom.
 */
object PhysicsOverlayCollector {
    const val DEFAULT_MAX_OBJECTS: Int = 96

    fun collect(
        scene: SceneStore,
        cameraPos: Vec3,
        maxRangeMeters: Float,
        maxObjects: Int = DEFAULT_MAX_OBJECTS,
    ): PhysicsOverlayFramePlan {
        if (!maxRangeMeters.isFinite() || maxRangeMeters <= 0f || maxObjects <= 0) {
            return PhysicsOverlayFramePlan(emptyList(), emptyList())
        }
        val maxRangeSq = maxRangeMeters * maxRangeMeters
        val candidates = ArrayList<PhysicsOverlayTarget>()
        val missingByLocalId = HashMap<Long, UUID>()
        val nearbyObjects = ArrayList<SimObject>()
        scene.queryVisibleWorldObjects(
            camX = cameraPos.x,
            camY = cameraPos.y,
            camZ = cameraPos.z,
            maxDistanceMeters = maxRangeMeters,
            culler = null,
            outObjects = nearbyObjects,
        )

        for (i in 0 until nearbyObjects.size) {
            val obj = nearbyObjects[i]
            if (obj.pcode == PCode.AVATAR) continue
            if (obj.attachmentPoint != 0) continue
            val meshId = PhysicsShapeOverlayPalette.meshAssetIdOf(obj)
            if (obj.isTemporaryOnRez && meshId == null) continue
            val (pos, rot) = scene.worldTransform(obj) ?: continue
            val dx = pos.x - cameraPos.x
            val dy = pos.y - cameraPos.y
            val dz = pos.z - cameraPos.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (!distSq.isFinite() || distSq > maxRangeSq) continue

            val shapeType = PhysicsShapeOverlayPalette.resolveShapeType(obj)
            candidates.add(
                PhysicsOverlayTarget(
                    localId = obj.localId,
                    fullId = obj.fullId,
                    worldPos = pos,
                    worldRot = rot,
                    scale = obj.scale,
                    physicsShapeType = shapeType,
                    meshAssetId = meshId,
                    distanceSq = distSq,
                ),
            )
            if (obj.physicsData == null) {
                val id = obj.fullId
                if (id != null && (id.mostSignificantBits != 0L || id.leastSignificantBits != 0L)) {
                    missingByLocalId[obj.localId] = id
                }
            }
        }

        candidates.sortBy { it.distanceSq }
        val finalTargets = if (candidates.size > maxObjects) {
            candidates.subList(0, maxObjects).toList()
        } else {
            candidates
        }
        val missingIds = ArrayList<UUID>(finalTargets.size)
        for (target in finalTargets) {
            missingByLocalId[target.localId]?.let { missingIds.add(it) }
        }
        return PhysicsOverlayFramePlan(finalTargets, missingIds)
    }

    /** Distance helper exposed for tests. */
    fun distanceMeters(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

/**
 * The Filament overlay retains renderables until its next rebuild, unlike the immediate GLES pass.
 * Its access-ordered cache must retain at least one entry per collected object: every cache hit
 * or upload is touched before that object's renderable is added, so only prior-frame entries can
 * be evicted during a rebuild. Both the collector and cache use the same maximum.
 */
internal fun <K, V> LinkedHashMap<K, V>.trimPhysicsOverlayGpuCache(onEvict: (V) -> Unit) {
    while (size > PhysicsOverlayCollector.DEFAULT_MAX_OBJECTS) {
        val iterator = entries.iterator()
        val eldest = iterator.next()
        val value = eldest.value
        iterator.remove()
        onEvict(value)
    }
}
