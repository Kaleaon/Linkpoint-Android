package app.linkpoint.core.scene

import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/** A 3D ray in region space (`origin + t * dir`, where [dir] is normalized). */
data class Ray3(val origin: Vec3, val dir: Vec3) {
    fun pointAt(t: Float): Vec3 = Vec3(origin.x + dir.x * t, origin.y + dir.y * t, origin.z + dir.z * t)
}

/** Result of ray-casting against the live [SceneStore]. */
data class PickHit(
    val obj: SimObject,
    val distance: Float,
    val worldPoint: Vec3,
    val localPoint: Vec3,
    val faceIndex: Int,
    val uv: Vec3,
    val isAvatar: Boolean,
    val fullId: UUID?,
)

/**
 * Pure-Kotlin 3D world ray picker for touch taps, Mouselook center-reticle interaction,
 * and Game Controller `Interact` targeting.
 *
 * Uses exact oriented bounding box (OBB) intersection in each object's local frame so
 * prims, meshes, linkset children, and avatars pick accurately regardless of rotation.
 */
object WorldPicker {
    private const val MIN_PICK_DIST = 0.05f
    private const val MAX_PICK_DIST = 256f

    /**
     * Build a world-space ray passing through normalized screen coordinates `(normX, normY)`
     * where `(0, 0)` is top-left and `(1, 1)` is bottom-right.
     */
    fun screenToRay(
        normX: Float,
        normY: Float,
        eye: Vec3,
        lookAt: Vec3,
        upHint: Vec3 = Vec3(0f, 0f, 1f),
        fovYDegrees: Float = 60f,
        aspect: Float = 16f / 9f,
    ): Ray3 {
        val fwd = normalize(lookAt - eye)
        val right = normalize(cross(fwd, upHint))
        val camUp = normalize(cross(right, fwd))

        val ndcX = (normX * 2f - 1f).coerceIn(-1f, 1f)
        val ndcY = (1f - normY * 2f).coerceIn(-1f, 1f)
        val tanHalfFov = tan(Math.toRadians((fovYDegrees * 0.5).coerceIn(5.0, 85.0))).toFloat()

        val dx = fwd.x + right.x * (ndcX * aspect * tanHalfFov) + camUp.x * (ndcY * tanHalfFov)
        val dy = fwd.y + right.y * (ndcX * aspect * tanHalfFov) + camUp.y * (ndcY * tanHalfFov)
        val dz = fwd.z + right.z * (ndcX * aspect * tanHalfFov) + camUp.z * (ndcY * tanHalfFov)
        return Ray3(eye, normalize(Vec3(dx, dy, dz)))
    }

    /** Cast a ray through the center of the viewport (used in Mouselook and with Gamepad Interact). */
    fun centerRay(eye: Vec3, lookAt: Vec3, fovYDegrees: Float = 60f, aspect: Float = 16f / 9f): Ray3 =
        screenToRay(0.5f, 0.5f, eye, lookAt, fovYDegrees = fovYDegrees, aspect = aspect)

    /**
     * Intersect [ray] against all non-HUD world objects and avatars in [scene].
     * Optionally ignores [ignoreLocalId] (e.g. our own avatar in mouselook).
     */
    fun pick(
        ray: Ray3,
        scene: SceneStore,
        ignoreLocalId: Long? = null,
        maxDistance: Float = MAX_PICK_DIST,
    ): PickHit? {
        var best: PickHit? = null
        var bestDist = maxDistance

        for (obj in scene.snapshot()) {
            if (obj.localId == ignoreLocalId) continue
            // Skip HUD attachments (they live in 2D HUD pass).
            val attachRoot = scene.attachmentRoot(obj)
            if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
            // Skip our own body attachments if ignoring self avatar.
            if (ignoreLocalId != null && attachRoot != null && attachRoot.parentId == ignoreLocalId) continue

            val wt = scene.worldTransform(obj) ?: continue
            val worldPos = wt.first
            val worldRot = wt.second

            // Avatars use a realistic human torso/body OBB; prims/meshes use their world scale.
            val halfExtents = if (obj.isAvatar) {
                val h = obj.scale.z.coerceIn(0.6f, 4.0f)
                Vec3(0.32f, 0.38f, h * 0.5f)
            } else {
                Vec3(
                    (obj.scale.x * 0.5f).coerceAtLeast(0.05f),
                    (obj.scale.y * 0.5f).coerceAtLeast(0.05f),
                    (obj.scale.z * 0.5f).coerceAtLeast(0.05f),
                )
            }

            // Quick bounding-sphere reject before transforming ray into local space.
            val toCenter = worldPos - ray.origin
            val proj = dot(toCenter, ray.dir)
            val boundRadiusSq = halfExtents.x * halfExtents.x + halfExtents.y * halfExtents.y + halfExtents.z * halfExtents.z
            val boundRadius = sqrt(boundRadiusSq)
            if (proj + boundRadius < MIN_PICK_DIST || proj - boundRadius > bestDist) continue
            val perpSq = dot(toCenter, toCenter) - proj * proj
            if (perpSq > boundRadiusSq * 1.05f) continue

            // Transform ray into object's local frame using conjugate(worldRot).
            val invRot = conjugate(worldRot)
            val localOrigin = invRot.rotate(ray.origin - worldPos)
            val localDir = invRot.rotate(ray.dir)

            val hit = intersectBox(localOrigin, localDir, halfExtents) ?: continue
            val t = hit.t
            if (t < MIN_PICK_DIST || t >= bestDist) continue

            bestDist = t
            val worldPt = ray.pointAt(t)
            val localPt = Vec3(
                localOrigin.x + localDir.x * t,
                localOrigin.y + localDir.y * t,
                localOrigin.z + localDir.z * t,
            )
            best = PickHit(
                obj = obj,
                distance = t,
                worldPoint = worldPt,
                localPoint = localPt,
                faceIndex = hit.faceIndex,
                uv = Vec3(hit.u, hit.v, 0f),
                isAvatar = obj.isAvatar,
                fullId = obj.fullId,
            )
        }
        return best
    }

    private data class BoxHit(val t: Float, val faceIndex: Int, val u: Float, val v: Float)

    private fun intersectBox(origin: Vec3, dir: Vec3, half: Vec3): BoxHit? {
        var tMin = -Float.MAX_VALUE
        var tMax = Float.MAX_VALUE
        var hitAxis = 0
        var hitSign = 1

        fun slab(o: Float, d: Float, h: Float, axis: Int): Boolean {
            if (abs(d) < 1e-7f) {
                return o >= -h && o <= h
            }
            val invD = 1f / d
            var t1 = (-h - o) * invD
            var t2 = (h - o) * invD
            var s = -1
            if (t1 > t2) {
                val tmp = t1; t1 = t2; t2 = tmp
                s = 1
            }
            if (t1 > tMin) {
                tMin = t1
                hitAxis = axis
                hitSign = s
            }
            if (t2 < tMax) tMax = t2
            return tMin <= tMax
        }

        if (!slab(origin.x, dir.x, half.x, 0)) return null
        if (!slab(origin.y, dir.y, half.y, 1)) return null
        if (!slab(origin.z, dir.z, half.z, 2)) return null
        if (tMax < 0f) return null

        val t = if (tMin >= 0f) tMin else tMax
        val px = origin.x + dir.x * t
        val py = origin.y + dir.y * t
        val pz = origin.z + dir.z * t

        // Map hit slab to SL box face index (0=+Z top, 1=+X, 2=+Y, 3=-X, 4=-Y, 5=-Z bottom) + UV.
        val (face, u, v) = when (hitAxis) {
            2 -> if (hitSign > 0) Triple(0, (px / (2f * half.x) + 0.5f).coerceIn(0f, 1f), (py / (2f * half.y) + 0.5f).coerceIn(0f, 1f))
            else Triple(5, (px / (2f * half.x) + 0.5f).coerceIn(0f, 1f), (py / (2f * half.y) + 0.5f).coerceIn(0f, 1f))
            0 -> if (hitSign > 0) Triple(1, (py / (2f * half.y) + 0.5f).coerceIn(0f, 1f), (pz / (2f * half.z) + 0.5f).coerceIn(0f, 1f))
            else Triple(3, (-py / (2f * half.y) + 0.5f).coerceIn(0f, 1f), (pz / (2f * half.z) + 0.5f).coerceIn(0f, 1f))
            else -> if (hitSign > 0) Triple(2, (-px / (2f * half.x) + 0.5f).coerceIn(0f, 1f), (pz / (2f * half.z) + 0.5f).coerceIn(0f, 1f))
            else Triple(4, (px / (2f * half.x) + 0.5f).coerceIn(0f, 1f), (pz / (2f * half.z) + 0.5f).coerceIn(0f, 1f))
        }
        return BoxHit(t, face, u, v)
    }

    private fun conjugate(q: Quat): Quat = Quat(-q.x, -q.y, -q.z, q.w)

    private fun dot(a: Vec3, b: Vec3): Float = a.x * b.x + a.y * b.y + a.z * b.z

    private fun cross(a: Vec3, b: Vec3): Vec3 = Vec3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x,
    )

    private fun normalize(v: Vec3): Vec3 {
        val len = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        return if (len > 1e-6f) Vec3(v.x / len, v.y / len, v.z / len) else Vec3(1f, 0f, 0f)
    }
}
