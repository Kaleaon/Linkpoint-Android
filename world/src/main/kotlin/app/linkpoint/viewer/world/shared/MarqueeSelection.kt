package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Screen-space 2D marquee drag rectangle in viewport pixel coordinates.
 */
data class MarqueeSelectionRect(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
) {
    val left: Float get() = min(startX, endX)
    val top: Float get() = min(startY, endY)
    val right: Float get() = max(startX, endX)
    val bottom: Float get() = max(startY, endY)
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * Pure-Kotlin screen-space frustum marquee selector shared by live and offline Build Studio.
 *
 * Projects candidate [SimObject] world bounds into viewport coordinates via
 * [WorldLabelProjector.projectWorldPoint], skips avatars and derendered objects, promotes
 * child prims to their linkset root, evaluates optional [candidateFilter] predicates, and
 * returns up to [maxCount] (default 255) distinct root local IDs sorted closest-first.
 */
object MarqueeSelectionProjector {
    const val MAX_WIRE_SELECTION_COUNT = 255
    const val DEFAULT_NEAR_PLANE = 0.1f
    const val DEFAULT_FAR_PLANE = 512f

    fun selectRootsInMarquee(
        rect: MarqueeSelectionRect,
        viewWidth: Int,
        viewHeight: Int,
        pose: CameraPose,
        fovDegrees: Float,
        scene: SceneStore,
        nearPlane: Float = DEFAULT_NEAR_PLANE,
        farPlane: Float = DEFAULT_FAR_PLANE,
        ignoreLocalId: Long? = null,
        derenderedIds: Set<UUID> = emptySet(),
        transformProvider: (SimObject) -> Pair<Vec3, Quat>? = { scene.worldTransform(it) },
        candidateFilter: ((SimObject, Vec3) -> Boolean)? = null,
        maxCount: Int = MAX_WIRE_SELECTION_COUNT,
        selectBySurrounding: Boolean = false,
    ): List<Long> {
        if (viewWidth <= 0 || viewHeight <= 0 || maxCount <= 0) return emptyList()
        val rectLeft = rect.left.coerceIn(0f, viewWidth.toFloat())
        val rectRight = rect.right.coerceIn(0f, viewWidth.toFloat())
        val rectTop = rect.top.coerceIn(0f, viewHeight.toFloat())
        val rectBottom = rect.bottom.coerceIn(0f, viewHeight.toFloat())
        if (!rectLeft.isFinite() || !rectRight.isFinite() || !rectTop.isFinite() || !rectBottom.isFinite()) {
            return emptyList()
        }

        val cap = maxCount.coerceAtMost(MAX_WIRE_SELECTION_COUNT)
        val matchedRoots = LinkedHashMap<Long, Float>()
        val snapshot = scene.snapshot()
        for (obj in snapshot) {
            if (obj.isAvatar) continue
            if (ignoreLocalId != null && obj.localId == ignoreLocalId) continue
            val objFullId = obj.fullId
            if (objFullId != null && objFullId in derenderedIds) continue

            val (worldPos, worldRot) = transformProvider(obj) ?: (obj.position to obj.rotation)
            val matched = if (selectBySurrounding) {
                enclosedByMarquee(
                    worldPos = worldPos,
                    worldRot = worldRot,
                    scale = obj.scale,
                    rectLeft = rectLeft,
                    rectTop = rectTop,
                    rectRight = rectRight,
                    rectBottom = rectBottom,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                )
            } else {
                overlapsMarquee(
                    worldPos = worldPos,
                    worldRot = worldRot,
                    scale = obj.scale,
                    rectLeft = rectLeft,
                    rectTop = rectTop,
                    rectRight = rectRight,
                    rectBottom = rectBottom,
                    pose = pose,
                    fovDegrees = fovDegrees,
                    nearPlane = nearPlane,
                    farPlane = farPlane,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                )
            }
            if (!matched) {
                continue
            }

            val root = scene.linksetRoot(obj) ?: obj
            if (root.isAvatar) continue
            if (ignoreLocalId != null && root.localId == ignoreLocalId) continue
            val rootFullId = root.fullId
            if (rootFullId != null && rootFullId in derenderedIds) continue
            if (candidateFilter != null && !candidateFilter(root, pose.eye)) continue

            val rootPos = transformProvider(root)?.first ?: root.position
            val dx = rootPos.x - pose.eye.x
            val dy = rootPos.y - pose.eye.y
            val dz = rootPos.z - pose.eye.z
            val distSq = dx * dx + dy * dy + dz * dz
            val existing = matchedRoots[root.localId]
            if (existing == null || distSq < existing) {
                matchedRoots[root.localId] = distSq
            }
        }

        return matchedRoots.entries
            .sortedBy { it.value }
            .take(cap)
            .map { it.key }
    }

    private fun overlapsMarquee(
        worldPos: Vec3,
        worldRot: Quat,
        scale: Vec3,
        rectLeft: Float,
        rectTop: Float,
        rectRight: Float,
        rectBottom: Float,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        val center = WorldLabelProjector.projectWorldPoint(
            worldPoint = worldPos,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = viewWidth,
            height = viewHeight,
        )
        if (center != null &&
            center.x in rectLeft..rectRight &&
            center.y in rectTop..rectBottom
        ) {
            return true
        }

        val hx = abs(scale.x) * 0.5f
        val hy = abs(scale.y) * 0.5f
        val hz = abs(scale.z) * 0.5f
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var projectedCount = 0

        if (center != null) {
            minX = min(minX, center.x)
            minY = min(minY, center.y)
            maxX = max(maxX, center.x)
            maxY = max(maxY, center.y)
            projectedCount++
        }

        for (sx in -1..1 step 2) {
            for (sy in -1..1 step 2) {
                for (sz in -1..1 step 2) {
                    val corner = worldPos + worldRot.rotate(Vec3(sx * hx, sy * hy, sz * hz))
                    val proj = WorldLabelProjector.projectWorldPoint(
                        worldPoint = corner,
                        pose = pose,
                        fovDegrees = fovDegrees,
                        nearPlane = nearPlane,
                        farPlane = farPlane,
                        width = viewWidth,
                        height = viewHeight,
                    ) ?: continue
                    if (proj.x in rectLeft..rectRight && proj.y in rectTop..rectBottom) {
                        return true
                    }
                    minX = min(minX, proj.x)
                    minY = min(minY, proj.y)
                    maxX = max(maxX, proj.x)
                    maxY = max(maxY, proj.y)
                    projectedCount++
                }
            }
        }
        if (projectedCount == 0) return false
        return maxX >= rectLeft && minX <= rectRight && maxY >= rectTop && minY <= rectBottom
    }

    private fun enclosedByMarquee(
        worldPos: Vec3,
        worldRot: Quat,
        scale: Vec3,
        rectLeft: Float,
        rectTop: Float,
        rectRight: Float,
        rectBottom: Float,
        pose: CameraPose,
        fovDegrees: Float,
        nearPlane: Float,
        farPlane: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean {
        if (rectRight <= rectLeft || rectBottom <= rectTop) return false
        val center = WorldLabelProjector.projectWorldPoint(
            worldPoint = worldPos,
            pose = pose,
            fovDegrees = fovDegrees,
            nearPlane = nearPlane,
            farPlane = farPlane,
            width = viewWidth,
            height = viewHeight,
        ) ?: return false
        if (center.x !in rectLeft..rectRight || center.y !in rectTop..rectBottom) {
            return false
        }

        val hx = abs(scale.x) * 0.5f
        val hy = abs(scale.y) * 0.5f
        val hz = abs(scale.z) * 0.5f
        for (sx in -1..1 step 2) {
            for (sy in -1..1 step 2) {
                for (sz in -1..1 step 2) {
                    val corner = worldPos + worldRot.rotate(Vec3(sx * hx, sy * hy, sz * hz))
                    val proj = WorldLabelProjector.projectWorldPoint(
                        worldPoint = corner,
                        pose = pose,
                        fovDegrees = fovDegrees,
                        nearPlane = nearPlane,
                        farPlane = farPlane,
                        width = viewWidth,
                        height = viewHeight,
                    ) ?: return false
                    if (proj.x !in rectLeft..rectRight || proj.y !in rectTop..rectBottom) {
                        return false
                    }
                }
            }
        }
        return true
    }
}
