package app.linkpoint.core.scene

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Immutable per-object dead-reckoning error-smoothing state, updated on packet arrival. */
internal data class MotionState(
    val timestampNanos: Long,
    val posError: Vec3,
    val rotError: Quat,
    val hasPosError: Boolean,
    val hasRotError: Boolean,
) {
    val hasError: Boolean get() = hasPosError || hasRotError
}

internal class BoundedMotionQueue(private val maxIds: Int) {
    private val lock = Any()
    private val ids = HashSet<Long>()
    private var overflowed = false

    fun addAll(movedIds: List<Long>) {
        if (movedIds.isEmpty()) return
        synchronized(lock) {
            if (overflowed) return
            for (i in 0 until movedIds.size) {
                ids.add(movedIds[i])
                if (ids.size > maxIds) {
                    ids.clear()
                    overflowed = true
                    return
                }
            }
        }
    }

    fun drain(): SceneStore.MotionDirtyBatch = synchronized(lock) {
        if (overflowed) {
            overflowed = false
            ids.clear()
            return SceneStore.MotionDirtyBatch.OVERFLOW
        }
        if (ids.isEmpty()) return SceneStore.MotionDirtyBatch.EMPTY
        val out = LongArray(ids.size)
        var idx = 0
        for (id in ids) out[idx++] = id
        ids.clear()
        SceneStore.MotionDirtyBatch(out, overflowed = false)
    }

    fun clear() = synchronized(lock) {
        ids.clear()
        overflowed = false
    }
}

private const val POS_ERROR_EPS = 1e-4f
private const val ROT_ERROR_EPS = 1e-6f
private const val KINEMATICS_EPS_SQ = 1e-6f
private val EMPTY_LONG_ARRAY = LongArray(0)

internal fun SceneStore.interpolatedWorldTransformHelper(
    o: SimObject,
    nowNanos: Long,
): Pair<Vec3, Quat>? {
    var (pos, rot) = interpolatedLocalTransform(o, nowNanos)
    var cur = o
    var depth = 0
    while (cur.parentId != 0L) {
        val p = objects[cur.parentId] ?: return null
        val (pPos, pRot) = interpolatedLocalTransform(p, nowNanos)
        pos = pPos + pRot.rotate(pos)
        rot = (pRot * rot).normalized()
        cur = p
        if (++depth > 8) return null
    }
    return pos to rot
}

internal fun SceneStore.activeMovingLocalIdsHelper(nowNanos: Long): LongArray {
    if (activeMovingIds.isEmpty()) return EMPTY_LONG_ARRAY
    val out = LinkedHashSet<Long>(activeMovingIds.size * 2)
    val it = activeMovingIds.iterator()
    while (it.hasNext()) {
        val id = it.next()
        val obj = objects[id]
        if (obj == null) {
            it.remove()
            motionStates.remove(id)
            continue
        }
        if (!hasActiveLocalKinematics(obj)) {
            val st = motionStates[id]
            val elapsedSec = if (st != null) ((nowNanos - st.timestampNanos) * 1e-9).toFloat() else Float.MAX_VALUE
            if (st == null || !st.hasError || elapsedSec >= SceneStore.ERROR_SETTLE_SECONDS) {
                it.remove()
                motionStates.remove(id)
                // Include one final frame so renderers land on exact authoritative rest pose.
                addWithDescendants(id, out)
                continue
            }
        }
        addWithDescendants(id, out)
    }
    if (out.isEmpty()) return EMPTY_LONG_ARRAY
    val arr = LongArray(out.size)
    var idx = 0
    for (id in out) arr[idx++] = id
    return arr
}

private fun SceneStore.addWithDescendants(rootId: Long, out: MutableSet<Long>) {
    if (!out.add(rootId)) return
    val direct = childrenByParent[rootId] ?: return
    if (direct.isEmpty()) return
    var frontier = direct.toList()
    var depth = 0
    while (frontier.isNotEmpty() && depth++ < 8) {
        var next: ArrayList<Long>? = null
        for (cid in frontier) {
            if (!out.add(cid)) continue
            val grand = childrenByParent[cid]
            if (grand != null && grand.isNotEmpty()) {
                val n = next ?: ArrayList<Long>().also { next = it }
                n.addAll(grand)
            }
        }
        frontier = next ?: break
    }
}

internal fun hasActiveAngularVelocityHelper(o: SimObject): Boolean = hasActiveLocalAngularKinematics(o)

internal fun SceneStore.hasActiveRelativeKinematicsHelper(o: SimObject, root: SimObject): Boolean {
    var cur = o
    var depth = 0
    while (true) {
        if (hasActiveLocalAngularKinematics(cur)) return true
        if (cur.localId == root.localId) return false
        cur = objects[cur.parentId] ?: return false
        if (++depth > 8) return false
    }
}

internal fun SceneStore.hasActiveWorldKinematicsHelper(o: SimObject): Boolean {
    var cur = o
    var depth = 0
    while (true) {
        if (hasActiveLocalKinematics(cur) || motionStates[cur.localId]?.hasError == true) {
            return true
        }
        if (cur.parentId == 0L) return false
        cur = objects[cur.parentId] ?: return false
        if (++depth > 8) return false
    }
}

private fun hasActiveLocalLinearKinematics(o: SimObject): Boolean = o.parentId == 0L && (
    o.velocity.dot(o.velocity) > KINEMATICS_EPS_SQ ||
        o.acceleration.dot(o.acceleration) > KINEMATICS_EPS_SQ
    )

private fun hasActiveLocalAngularKinematics(o: SimObject): Boolean = (o.parentId == 0L || !o.isAvatar) &&
    o.angularVelocity.dot(o.angularVelocity) > KINEMATICS_EPS_SQ

private fun hasActiveLocalKinematics(o: SimObject): Boolean = hasActiveLocalLinearKinematics(o) || hasActiveLocalAngularKinematics(o)

private fun SceneStore.interpolatedLocalTransform(o: SimObject, nowNanos: Long): Pair<Vec3, Quat> {
    val st = motionStates[o.localId]
    val hasLinear = hasActiveLocalLinearKinematics(o)
    val hasAngular = hasActiveLocalAngularKinematics(o)
    if (!hasLinear && !hasAngular && (st == null || !st.hasError)) {
        return o.position to o.rotation
    }
    val ts = st?.timestampNanos ?: o.motionTimestampNanos
    val rawDtSeconds = if (ts > 0L) ((nowNanos - ts) * 1e-9).coerceAtLeast(0.0) else 0.0
    val clampedDt = rawDtSeconds.coerceAtMost(SceneStore.MAX_EXTRAPOLATION_SECONDS.toDouble())
    val linearDt = clampedDt.toFloat()
    val clampAngular = o.isAvatar || (o.updateFlags and SceneStore.FLAGS_USE_PHYSICS) != 0L || hasLinear
    val angularDt = if (clampAngular) clampedDt else rawDtSeconds
    val extrapPos = if (hasLinear && linearDt > 0f) {
        o.position + o.velocity * linearDt + o.acceleration * (0.5f * linearDt * linearDt)
    } else {
        o.position
    }
    val extrapRot = if (hasAngular && angularDt > 0.0) {
        o.rotation.stepAngularVelocity(o.angularVelocity, angularDt)
    } else {
        o.rotation
    }
    if (st == null || !st.hasError || rawDtSeconds >= SceneStore.ERROR_SETTLE_SECONDS.toDouble()) {
        return extrapPos to extrapRot
    }
    val decay = exp(-rawDtSeconds / SceneStore.ERROR_DECAY_TAU_SECONDS.toDouble()).toFloat()
    val finalPos = if (st.hasPosError) extrapPos + st.posError * decay else extrapPos
    val finalRot = if (st.hasRotError) {
        (Quat.slerp(Quat.IDENTITY, st.rotError, decay) * extrapRot).normalized()
    } else {
        extrapRot
    }
    return finalPos to finalRot
}

internal fun SceneStore.recordMotionStateHelper(prev: SimObject?, next: SimObject, nowNanos: Long) {
    val hasKinematics = hasActiveLocalKinematics(next)
    if (prev == null || prev.parentId != next.parentId) {
        motionStates.remove(next.localId)
        if (hasKinematics) activeMovingIds.add(next.localId) else activeMovingIds.remove(next.localId)
        return
    }
    val (predPos, predRot) = interpolatedLocalTransform(prev, nowNanos)
    val posDiff = predPos - next.position
    val posErrLen = posDiff.length()
    if (!posErrLen.isFinite() || posErrLen > SceneStore.MAX_SMOOTH_ERROR_METERS) {
        motionStates.remove(next.localId)
        if (hasKinematics) activeMovingIds.add(next.localId) else activeMovingIds.remove(next.localId)
        return
    }
    var rotDiff = (predRot * next.rotation.inverse()).normalized()
    if (rotDiff.w < 0f) {
        rotDiff = Quat(-rotDiff.x, -rotDiff.y, -rotDiff.z, -rotDiff.w)
    }
    val hasPosError = posErrLen > POS_ERROR_EPS
    val hasRotError = (1f - rotDiff.w) > ROT_ERROR_EPS
    if (hasPosError || hasRotError) {
        motionStates[next.localId] = MotionState(
            timestampNanos = nowNanos,
            posError = if (hasPosError) posDiff else Vec3.ZERO,
            rotError = if (hasRotError) rotDiff else Quat.IDENTITY,
            hasPosError = hasPosError,
            hasRotError = hasRotError,
        )
        activeMovingIds.add(next.localId)
    } else {
        motionStates.remove(next.localId)
        if (hasKinematics) activeMovingIds.add(next.localId) else activeMovingIds.remove(next.localId)
    }
}

internal fun SceneStore.worldTransformHelper(o: SimObject): Pair<Vec3, Quat>? {
    var pos = o.position
    var rot = o.rotation
    var cur = o
    var depth = 0
    while (cur.parentId != 0L) {
        val p = objects[cur.parentId] ?: return null
        pos = p.position + p.rotation.rotate(pos)
        rot = p.rotation * rot
        cur = p
        if (++depth > 8) return null
    }
    return pos to rot
}

internal fun SceneStore.worldPositionHelper(o: SimObject, out: FloatArray, offset: Int): Boolean {
    var px = o.position.x
    var py = o.position.y
    var pz = o.position.z
    var cur = o
    var depth = 0
    while (cur.parentId != 0L) {
        val p = objects[cur.parentId] ?: return false
        val q = p.rotation
        val tx = 2f * (q.y * pz - q.z * py)
        val ty = 2f * (q.z * px - q.x * pz)
        val tz = 2f * (q.x * py - q.y * px)
        val rx = px + q.w * tx + (q.y * tz - q.z * ty)
        val ry = py + q.w * ty + (q.z * tx - q.x * tz)
        val rz = pz + q.w * tz + (q.x * ty - q.y * tx)
        px = p.position.x + rx
        py = p.position.y + ry
        pz = p.position.z + rz
        cur = p
        if (++depth > 8) return false
    }
    out[offset] = px
    out[offset + 1] = py
    out[offset + 2] = pz
    return true
}

internal fun SceneStore.worldTransformIntoHelper(o: SimObject, out: FloatArray, offset: Int): Boolean {
    var px = o.position.x
    var py = o.position.y
    var pz = o.position.z
    var rx = o.rotation.x
    var ry = o.rotation.y
    var rz = o.rotation.z
    var rw = o.rotation.w
    var cur = o
    var depth = 0
    while (cur.parentId != 0L) {
        val p = objects[cur.parentId] ?: return false
        val q = p.rotation
        val tx = 2f * (q.y * pz - q.z * py)
        val ty = 2f * (q.z * px - q.x * pz)
        val tz = 2f * (q.x * py - q.y * px)
        px = p.position.x + px + q.w * tx + (q.y * tz - q.z * ty)
        py = p.position.y + py + q.w * ty + (q.z * tx - q.x * tz)
        pz = p.position.z + pz + q.w * tz + (q.x * ty - q.y * tx)

        val nrx = q.w * rx + q.x * rw + q.y * rz - q.z * ry
        val nry = q.w * ry - q.x * rz + q.y * rw + q.z * rx
        val nrz = q.w * rz + q.x * ry - q.y * rx + q.z * rw
        val nrw = q.w * rw - q.x * rx - q.y * ry - q.z * rz
        rx = nrx
        ry = nry
        rz = nrz
        rw = nrw
        cur = p
        if (++depth > 8) return false
    }
    out[offset] = px
    out[offset + 1] = py
    out[offset + 2] = pz
    out[offset + 3] = rx
    out[offset + 4] = ry
    out[offset + 5] = rz
    out[offset + 6] = rw
    return true
}

internal fun SceneStore.linksetRootHelper(o: SimObject): SimObject? {
    if (o.isAvatar) return null
    val resolved = attachmentRoot(o) ?: root(o) ?: return null
    return if (resolved.isAvatar) null else resolved
}

internal fun SceneStore.linksetMembersHelper(o: SimObject): List<SimObject> {
    if (o.isAvatar) return emptyList()
    val rootObj = linksetRoot(o) ?: return listOf(o)
    val visited = HashSet<Long>()
    visited.add(rootObj.localId)
    val descendants = ArrayList<SimObject>()
    var frontier = ArrayList<Long>()
    childrenByParent[rootObj.localId]?.forEach { cid ->
        if (!visited.add(cid)) return@forEach
        val child = objects[cid] ?: return@forEach
        if (child.isAvatar) return@forEach
        descendants += child
        frontier += child.localId
    }
    var depth = 1
    while (frontier.isNotEmpty() && depth++ <= 8) {
        var next: ArrayList<Long>? = null
        for (i in 0 until frontier.size) {
            val children = childrenByParent[frontier[i]] ?: continue
            for (cid in children) {
                if (!visited.add(cid)) continue
                val child = objects[cid] ?: continue
                if (child.isAvatar) continue
                descendants += child
                val n = next ?: ArrayList<Long>().also { next = it }
                n += child.localId
            }
        }
        frontier = next ?: break
    }
    if (descendants.size > 1) {
        descendants.sortBy { it.localId }
    }
    val out = ArrayList<SimObject>(1 + descendants.size)
    out += rootObj
    out.addAll(descendants)
    return out
}

internal fun SceneStore.membersHelper(root: SimObject): List<SimObject> {
    val out = ArrayList<SimObject>()
    collectLinksetSubtree(root, out)
    return out
}

internal fun SceneStore.relativeTransformHelper(o: SimObject, root: SimObject): Pair<Vec3, Quat>? {
    var pos = o.position
    var rot = o.rotation
    var cur = o
    var depth = 0
    while (cur.localId != root.localId) {
        val p = objects[cur.parentId] ?: return null
        pos = p.position + p.rotation.rotate(pos)
        rot = p.rotation * rot
        cur = p
        if (++depth > 8) return null
    }
    return pos to rot
}

private fun SceneStore.interpolatedLocalRotation(o: SimObject, nowNanos: Long): Quat {
    if (!hasActiveLocalAngularKinematics(o)) return o.rotation
    val ts = motionStates[o.localId]?.timestampNanos ?: o.motionTimestampNanos
    val rawDtSeconds = if (ts > 0L) ((nowNanos - ts) * 1e-9).coerceAtLeast(0.0) else 0.0
    if (rawDtSeconds <= 0.0) return o.rotation
    val clampAngular = o.isAvatar || (o.updateFlags and SceneStore.FLAGS_USE_PHYSICS) != 0L || hasActiveLocalLinearKinematics(o)
    val angularDt = if (clampAngular) rawDtSeconds.coerceAtMost(SceneStore.MAX_EXTRAPOLATION_SECONDS.toDouble()) else rawDtSeconds
    return if (angularDt > 0.0) o.rotation.stepAngularVelocity(o.angularVelocity, angularDt) else o.rotation
}

private fun SceneStore.interpolatedLocalRotationInto(
    o: SimObject,
    nowNanos: Long,
    out: FloatArray,
    offset: Int,
) {
    var rx = o.rotation.x
    var ry = o.rotation.y
    var rz = o.rotation.z
    var rw = o.rotation.w
    if (hasActiveLocalAngularKinematics(o)) {
        val ts = motionStates[o.localId]?.timestampNanos ?: o.motionTimestampNanos
        val rawDtSeconds = if (ts > 0L) ((nowNanos - ts) * 1e-9).coerceAtLeast(0.0) else 0.0
        val clampAngular = o.isAvatar || (o.updateFlags and SceneStore.FLAGS_USE_PHYSICS) != 0L || hasActiveLocalLinearKinematics(o)
        val angularDt = if (clampAngular) rawDtSeconds.coerceAtMost(SceneStore.MAX_EXTRAPOLATION_SECONDS.toDouble()) else rawDtSeconds
        if (angularDt > 0.0) {
            val ox = o.angularVelocity.x.toDouble()
            val oy = o.angularVelocity.y.toDouble()
            val oz = o.angularVelocity.z.toDouble()
            val speed = sqrt(ox * ox + oy * oy + oz * oz)
            val totalAngle = speed * angularDt
            if (speed.isFinite() && speed >= 1e-6 && totalAngle.isFinite()) {
                val twoPi = 2.0 * PI
                var wrapped = totalAngle % twoPi
                if (wrapped < 0.0) wrapped += twoPi
                if (wrapped >= 1e-6 && (twoPi - wrapped) >= 1e-6) {
                    val invSpeed = 1.0 / speed
                    val half = wrapped * 0.5
                    val s = sin(half)
                    val dx = (ox * invSpeed * s).toFloat()
                    val dy = (oy * invSpeed * s).toFloat()
                    val dz = (oz * invSpeed * s).toFloat()
                    val dw = cos(half).toFloat()
                    val nrx = dw * rx + dx * rw + dy * rz - dz * ry
                    val nry = dw * ry - dx * rz + dy * rw + dz * rx
                    val nrz = dw * rz + dx * ry - dy * rx + dz * rw
                    val nrw = dw * rw - dx * rx - dy * ry - dz * rz
                    rx = nrx
                    ry = nry
                    rz = nrz
                    rw = nrw
                }
            }
            val len = sqrt(rx * rx + ry * ry + rz * rz + rw * rw)
            if (len > 1e-6f) {
                val inv = 1f / len
                rx *= inv
                ry *= inv
                rz *= inv
                rw *= inv
            } else {
                rx = 0f
                ry = 0f
                rz = 0f
                rw = 1f
            }
        }
    }
    out[offset] = rx
    out[offset + 1] = ry
    out[offset + 2] = rz
    out[offset + 3] = rw
}

internal fun SceneStore.interpolatedRelativeTransformHelper(
    o: SimObject,
    root: SimObject,
    nowNanos: Long,
): Pair<Vec3, Quat>? {
    var pos = o.position
    var rot = interpolatedLocalRotation(o, nowNanos)
    var cur = o
    var depth = 0
    while (cur.localId != root.localId) {
        val p = objects[cur.parentId] ?: return null
        val pRot = interpolatedLocalRotation(p, nowNanos)
        pos = p.position + pRot.rotate(pos)
        rot = (pRot * rot).normalized()
        cur = p
        if (++depth > 8) return null
    }
    return pos to rot
}

internal fun SceneStore.interpolatedRelativeTransformIntoHelper(
    o: SimObject,
    root: SimObject,
    out: FloatArray,
    offset: Int,
    nowNanos: Long,
): Boolean {
    var check = o
    var checkDepth = 0
    while (check.localId != root.localId) {
        check = objects[check.parentId] ?: return false
        if (++checkDepth > 8) return false
    }
    var px = o.position.x
    var py = o.position.y
    var pz = o.position.z
    interpolatedLocalRotationInto(o, nowNanos, out, offset + 3)
    var rx = out[offset + 3]
    var ry = out[offset + 4]
    var rz = out[offset + 5]
    var rw = out[offset + 6]
    var cur = o
    var depth = 0
    while (cur.localId != root.localId) {
        val p = objects[cur.parentId] ?: return false
        interpolatedLocalRotationInto(p, nowNanos, out, offset + 3)
        val pqx = out[offset + 3]
        val pqy = out[offset + 4]
        val pqz = out[offset + 5]
        val pqw = out[offset + 6]

        val tx = 2f * (pqy * pz - pqz * py)
        val ty = 2f * (pqz * px - pqx * pz)
        val tz = 2f * (pqx * py - pqy * px)
        px = p.position.x + px + pqw * tx + (pqy * tz - pqz * ty)
        py = p.position.y + py + pqw * ty + (pqz * tx - pqx * tz)
        pz = p.position.z + pz + pqw * tz + (pqx * ty - pqy * tx)

        val nrx = pqw * rx + pqx * rw + pqy * rz - pqz * ry
        val nry = pqw * ry - pqx * rz + pqy * rw + pqz * rx
        val nrz = pqw * rz + pqx * ry - pqy * rx + pqz * rw
        val nrw = pqw * rw - pqx * rx - pqy * ry - pqz * rz
        val len = sqrt(nrx * nrx + nry * nry + nrz * nrz + nrw * nrw)
        if (len > 1e-6f) {
            val inv = 1f / len
            rx = nrx * inv
            ry = nry * inv
            rz = nrz * inv
            rw = nrw * inv
        } else {
            rx = 0f
            ry = 0f
            rz = 0f
            rw = 1f
        }
        cur = p
        if (++depth > 8) return false
    }
    out[offset] = px
    out[offset + 1] = py
    out[offset + 2] = pz
    out[offset + 3] = rx
    out[offset + 4] = ry
    out[offset + 5] = rz
    out[offset + 6] = rw
    return true
}
