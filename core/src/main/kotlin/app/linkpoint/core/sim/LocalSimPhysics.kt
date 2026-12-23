package app.linkpoint.core.sim

import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin fixed-rate avatar physics step module for [LocalGridServer].
 *
 * Integrates walk, run, strafe, fly, turn-rate yaw, jump, crouch, continuous gravity,
 * sit/stand state, rotated OBB prim collisions with rotated AABB broadphase, and region boundary clamping
 * using a fixed tick interval [FIXED_DT] so avatar motion is independent of UDP packet rate.
 */
object LocalSimPhysics {
    const val TICK_HZ: Int = 20
    const val TICK_INTERVAL_MS: Long = 1000L / TICK_HZ
    const val FIXED_DT: Float = 1f / TICK_HZ

    const val AVATAR_RADIUS: Float = 0.35f
    const val STANDING_HALF_HEIGHT: Float = 1.0f
    const val CROUCH_HALF_HEIGHT: Float = 0.6f
    const val SIT_GROUND_HALF_HEIGHT: Float = 0.5f
    const val DEFAULT_SIT_CLEARANCE: Float = 0.5f

    const val WALK_SPEED: Float = 3.2f
    const val RUN_SPEED: Float = 5.2f
    const val CROUCH_SPEED: Float = 1.8f
    const val FLY_SPEED: Float = 8.0f
    const val FAST_FLY_SPEED: Float = 14.0f
    const val FLY_VERTICAL_SPEED: Float = 5.0f
    const val TURN_RATE_RAD_PER_SEC: Float = 1.8f

    const val JUMP_VELOCITY: Float = 6.0f
    const val GRAVITY: Float = 9.81f
    const val MAX_FALL_SPEED: Float = 45.0f

    const val REGION_MIN: Float = 1.0f
    const val REGION_MAX: Float = 255.0f
    const val MAX_ALTITUDE: Float = 4096.0f

    private const val VERTICAL_OVERLAP_EPSILON: Float = 0.05f
    private const val WALKABLE_MIN_NORMAL_Z: Float = 0.7f
    private const val FLAT_NORMAL_Z_THRESHOLD: Float = 0.9999f
    private const val MAX_RAMP_STEP_UP: Float = 0.5f
    private const val SEPARATION_SLOP: Float = 1e-4f
    private const val AXIS_EPSILON: Float = 1e-6f
    private const val MAX_HORIZONTAL_RESOLVE_ITERS: Int = 3

    internal data class ColumnSample(
        val bottomZ: Float,
        val topZ: Float,
        val topNormalZ: Float,
    )

    internal data class WalkableSurface(
        val topZ: Float,
        val topNormalZ: Float,
    )

    internal data class HorizontalMtv(
        val pushX: Float,
        val pushY: Float,
        val normalX: Float,
        val normalY: Float,
    )

    data class PrimCollider(
        val localId: Long,
        val x: Float,
        val y: Float,
        val z: Float,
        val sx: Float,
        val sy: Float,
        val sz: Float,
        val rotation: Quat = Quat.IDENTITY,
    ) {
        val normalizedRotation: Quat = rotation.normalized()
        val inverseRotation: Quat = normalizedRotation.inverse()
        val halfSx: Float = abs(sx) * 0.5f
        val halfSy: Float = abs(sy) * 0.5f
        val halfSz: Float = abs(sz) * 0.5f

        val axisX: Vec3 = normalizedRotation.rotate(Vec3(1f, 0f, 0f))
        val axisY: Vec3 = normalizedRotation.rotate(Vec3(0f, 1f, 0f))
        val axisZ: Vec3 = normalizedRotation.rotate(Vec3(0f, 0f, 1f))

        val worldHalfX: Float = abs(axisX.x) * halfSx + abs(axisY.x) * halfSy + abs(axisZ.x) * halfSz
        val worldHalfY: Float = abs(axisX.y) * halfSx + abs(axisY.y) * halfSy + abs(axisZ.y) * halfSz
        val worldHalfZ: Float = abs(axisX.z) * halfSx + abs(axisY.z) * halfSy + abs(axisZ.z) * halfSz
        internal val isAxisAligned: Boolean =
            isCardinalAxis(axisX) && isCardinalAxis(axisY) && isCardinalAxis(axisZ)

        val minX: Float get() = x - worldHalfX
        val maxX: Float get() = x + worldHalfX
        val minY: Float get() = y - worldHalfY
        val maxY: Float get() = y + worldHalfY
        val minZ: Float get() = z - worldHalfZ
        val maxZ: Float get() = z + worldHalfZ

        /** Transform a world-space point into this prim's local coordinate frame. */
        fun worldToLocal(wx: Float, wy: Float, wz: Float): Vec3 {
            val dx = wx - x
            val dy = wy - y
            val dz = wz - z
            return Vec3(
                dx * axisX.x + dy * axisX.y + dz * axisX.z,
                dx * axisY.x + dy * axisY.y + dz * axisY.z,
                dx * axisZ.x + dy * axisZ.y + dz * axisZ.z,
            )
        }

        /** Broadphase rotated-AABB overlap check against an avatar box. */
        fun overlapsBroadphase(
            ax: Float,
            ay: Float,
            az: Float,
            halfX: Float = AVATAR_RADIUS,
            halfY: Float = AVATAR_RADIUS,
            halfZ: Float = STANDING_HALF_HEIGHT,
        ): Boolean = abs(ax - x) < worldHalfX + halfX - SEPARATION_SLOP &&
            abs(ay - y) < worldHalfY + halfY - SEPARATION_SLOP &&
            abs(az - z) < worldHalfZ + halfZ - SEPARATION_SLOP

        /** Broadphase horizontal rotated-AABB overlap check against an avatar footprint. */
        fun overlapsHorizontalBroadphase(
            ax: Float,
            ay: Float,
            radius: Float = AVATAR_RADIUS,
        ): Boolean = abs(ax - x) < worldHalfX + radius && abs(ay - y) < worldHalfY + radius

        /** Exact OBB-vs-avatar-box intersection test (rotated AABB broadphase + 15-axis SAT). */
        fun intersectsAvatar(
            ax: Float,
            ay: Float,
            az: Float,
            halfHeight: Float = STANDING_HALF_HEIGHT,
            verticalShrink: Float = 0f,
        ): Boolean {
            val effHalfZ = max(0f, halfHeight - verticalShrink)
            if (!overlapsBroadphase(ax, ay, az, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false

            val dx = ax - x
            val dy = ay - y
            val dz = az - z

            // 3 OBB local face axes.
            if (isSeparatedOnUnitAxis(dx, dy, dz, axisX.x, axisX.y, axisX.z, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ, halfSx)) return false
            if (isSeparatedOnUnitAxis(dx, dy, dz, axisY.x, axisY.y, axisY.z, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ, halfSy)) return false
            if (isSeparatedOnUnitAxis(dx, dy, dz, axisZ.x, axisZ.y, axisZ.z, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ, halfSz)) return false

            // 9 cross-product edge axes: e_i x u_j.
            // e_x x u_j = (0, -u_j.z, u_j.y)
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisX.z, axisX.y, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisY.z, axisY.y, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisZ.z, axisZ.y, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false

            // e_y x u_j = (u_j.z, 0, -u_j.x)
            if (isSeparatedOnCrossAxis(dx, dy, dz, axisX.z, 0f, -axisX.x, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, axisY.z, 0f, -axisY.x, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, axisZ.z, 0f, -axisZ.x, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false

            // e_z x u_j = (-u_j.y, u_j.x, 0)
            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisX.y, axisX.x, 0f, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisY.y, axisY.x, 0f, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisZ.y, axisZ.x, 0f, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return false

            return true
        }

        /**
         * Compute the minimum horizontal translation vector needed to separate an avatar box at
         * ([ax], [ay], [az]) from this OBB, or null if they do not intersect.
         */
        internal fun horizontalPushOut(
            ax: Float,
            ay: Float,
            az: Float,
            halfHeight: Float,
            oldX: Float = ax,
            oldY: Float = ay,
            oldZ: Float = az,
            verticalShrink: Float = 0f,
            travelVx: Float = 0f,
            travelVy: Float = 0f,
        ): HorizontalMtv? {
            val effHalfZ = max(0f, halfHeight - verticalShrink)
            if (!overlapsBroadphase(ax, ay, az, AVATAR_RADIUS, AVATAR_RADIUS, effHalfZ)) return null

            val dx = ax - x
            val dy = ay - y
            val dz = az - z
            val oldDx = oldX - x
            val oldDy = oldY - y
            val oldDz = oldZ - z

            var bestDist = Float.POSITIVE_INFINITY
            var bestPushX = 0f
            var bestPushY = 0f
            var bestNormX = 0f
            var bestNormY = 0f

            fun testAxis(lx: Float, ly: Float, lz: Float, fixedBoxRadius: Float = -1f): Boolean {
                val lenSq = lx * lx + ly * ly + lz * lz
                if (lenSq < 1e-10f) return true
                val invLen = 1f / sqrt(lenSq)
                val nx = lx * invLen
                val ny = ly * invLen
                val nz = lz * invLen

                val proj = dx * nx + dy * ny + dz * nz
                val rAvatar = abs(nx) * AVATAR_RADIUS + abs(ny) * AVATAR_RADIUS + abs(nz) * effHalfZ
                val rBox = if (fixedBoxRadius >= 0f) {
                    fixedBoxRadius
                } else {
                    abs(axisX.x * nx + axisX.y * ny + axisX.z * nz) * halfSx +
                        abs(axisY.x * nx + axisY.y * ny + axisY.z * nz) * halfSy +
                        abs(axisZ.x * nx + axisZ.y * ny + axisZ.z * nz) * halfSz
                }
                val sumR = rAvatar + rBox
                if (abs(proj) >= sumR) return false

                val horizLen = hypot(nx, ny)
                if (horizLen < 1e-4f) return true

                val oldProj = oldDx * nx + oldDy * ny + oldDz * nz
                val sign: Float
                val penetration: Float
                if (oldProj >= sumR - 1e-4f) {
                    sign = 1f
                    penetration = sumR - proj
                } else if (oldProj <= -(sumR - 1e-4f)) {
                    sign = -1f
                    penetration = sumR + proj
                } else {
                    val travelDot = travelVx * nx + travelVy * ny
                    if (travelDot > 1e-4f) {
                        sign = -1f
                        penetration = sumR + proj
                    } else if (travelDot < -1e-4f) {
                        sign = 1f
                        penetration = sumR - proj
                    } else if (proj > 0f || (proj == 0f && oldProj >= 0f)) {
                        sign = 1f
                        penetration = sumR - proj
                    } else {
                        sign = -1f
                        penetration = sumR + proj
                    }
                }

                val horizDist = penetration / horizLen
                if (horizDist < bestDist) {
                    bestDist = horizDist
                    val hnx = (nx / horizLen) * sign
                    val hny = (ny / horizLen) * sign
                    val pushMag = horizDist + SEPARATION_SLOP
                    bestNormX = hnx
                    bestNormY = hny
                    bestPushX = hnx * pushMag
                    bestPushY = hny * pushMag
                }
                return true
            }

            // World axes (broadphase already checked overlap, but needed as horizontal MTV candidates).
            if (!testAxis(1f, 0f, 0f, worldHalfX)) return null
            if (!testAxis(0f, 1f, 0f, worldHalfY)) return null
            if (!testAxis(0f, 0f, 1f, worldHalfZ)) return null

            // OBB local axes.
            if (!testAxis(axisX.x, axisX.y, axisX.z, halfSx)) return null
            if (!testAxis(axisY.x, axisY.y, axisY.z, halfSy)) return null
            if (!testAxis(axisZ.x, axisZ.y, axisZ.z, halfSz)) return null

            // 9 cross-product axes.
            if (!testAxis(0f, -axisX.z, axisX.y)) return null
            if (!testAxis(0f, -axisY.z, axisY.y)) return null
            if (!testAxis(0f, -axisZ.z, axisZ.y)) return null
            if (!testAxis(axisX.z, 0f, -axisX.x)) return null
            if (!testAxis(axisY.z, 0f, -axisY.x)) return null
            if (!testAxis(axisZ.z, 0f, -axisZ.x)) return null
            if (!testAxis(-axisX.y, axisX.x, 0f)) return null
            if (!testAxis(-axisY.y, axisY.x, 0f)) return null
            if (!testAxis(-axisZ.y, axisZ.x, 0f)) return null

            if (!bestDist.isFinite()) return null
            return HorizontalMtv(bestPushX, bestPushY, bestNormX, bestNormY)
        }

        /** Intersect a vertical line at ([px], [py]) with this OBB, returning bottom Z, top Z, and top face normal Z. */
        internal fun sampleVerticalColumn(px: Float, py: Float): ColumnSample? {
            val dx = px - x
            val dy = py - y

            var tMin = Float.NEGATIVE_INFINITY
            var tMax = Float.POSITIVE_INFINITY
            var topNormalZ = 1f

            fun clipSlab(axis: Vec3, halfExtent: Float): Boolean {
                val base = dx * axis.x + dy * axis.y
                val az = axis.z
                if (abs(az) < AXIS_EPSILON) {
                    return abs(base) <= halfExtent + 1e-5f
                }
                val invAz = 1f / az
                var t0 = (-halfExtent - base) * invAz
                var t1 = (halfExtent - base) * invAz
                if (t0 > t1) {
                    val tmp = t0
                    t0 = t1
                    t1 = tmp
                }
                if (t0 > tMin) tMin = t0
                if (t1 < tMax - 1e-4f) {
                    tMax = t1
                    topNormalZ = abs(az)
                } else if (t1 <= tMax + 1e-4f) {
                    tMax = min(tMax, t1)
                    topNormalZ = max(topNormalZ, abs(az))
                }
                return tMin <= tMax + 1e-5f
            }

            if (!clipSlab(axisX, halfSx)) return null
            if (!clipSlab(axisY, halfSy)) return null
            if (!clipSlab(axisZ, halfSz)) return null
            if (tMin > tMax + 1e-5f) return null
            val clampedMin = min(tMin, tMax)
            val clampedMax = max(tMin, tMax)
            return ColumnSample(
                bottomZ = z + clampedMin,
                topZ = z + clampedMax,
                topNormalZ = topNormalZ,
            )
        }

        /** Sample the highest walkable top surface of this OBB over the avatar's horizontal footprint. */
        internal fun walkableTopSurfaceOverFootprint(
            ax: Float,
            ay: Float,
            radius: Float = AVATAR_RADIUS,
        ): WalkableSurface? {
            if (!overlapsHorizontalBroadphase(ax, ay, radius)) return null
            var bestTopZ = Float.NEGATIVE_INFINITY
            var bestNormalZ = 0f

            fun sample(px: Float, py: Float) {
                val col = sampleVerticalColumn(px, py) ?: return
                if (col.topNormalZ >= WALKABLE_MIN_NORMAL_Z && col.topZ > bestTopZ) {
                    bestTopZ = col.topZ
                    bestNormalZ = col.topNormalZ
                }
            }

            visitFootprintSamples(ax, ay, radius, ::sample)
            return if (bestTopZ.isFinite()) WalkableSurface(bestTopZ, bestNormalZ) else null
        }

        /** Sample the highest top Z of this OBB (walkable or not) over the avatar's horizontal footprint. */
        internal fun topSurfaceOverFootprint(
            ax: Float,
            ay: Float,
            radius: Float = AVATAR_RADIUS,
        ): Float? {
            if (!overlapsHorizontalBroadphase(ax, ay, radius)) return null
            var bestTopZ = Float.NEGATIVE_INFINITY

            fun sample(px: Float, py: Float) {
                val col = sampleVerticalColumn(px, py) ?: return
                if (col.topZ > bestTopZ) bestTopZ = col.topZ
            }

            visitFootprintSamples(ax, ay, radius, ::sample)
            return if (bestTopZ.isFinite()) bestTopZ else null
        }

        /** Sample the lowest bottom Z of this OBB over the avatar's horizontal footprint. */
        internal fun bottomSurfaceOverFootprint(
            ax: Float,
            ay: Float,
            radius: Float = AVATAR_RADIUS,
        ): Float? {
            if (!overlapsHorizontalBroadphase(ax, ay, radius)) return null
            var bestBottomZ = Float.POSITIVE_INFINITY

            fun sample(px: Float, py: Float) {
                val col = sampleVerticalColumn(px, py) ?: return
                if (col.bottomZ < bestBottomZ) bestBottomZ = col.bottomZ
            }

            visitFootprintSamples(ax, ay, radius, ::sample)
            return if (bestBottomZ.isFinite()) bestBottomZ else null
        }

        private inline fun visitFootprintSamples(
            ax: Float,
            ay: Float,
            radius: Float,
            visitor: (Float, Float) -> Unit,
        ) {
            visitor(ax, ay)
            if (radius <= 0f) return
            visitor(ax - radius, ay - radius)
            visitor(ax + radius, ay - radius)
            visitor(ax - radius, ay + radius)
            visitor(ax + radius, ay + radius)
            visitor(ax - radius, ay)
            visitor(ax + radius, ay)
            visitor(ax, ay - radius)
            visitor(ax, ay + radius)
            // Closest points on the OBB to (ax, ay, z), high Z (top ridge), and low Z (bottom ridge),
            // clamped into the footprint square so narrow rotated beams and tilted ramp/ceiling ridges are caught.
            val ridgeProbeOffset = max(10f, worldHalfZ * 4f)
            visitClosestClampedPoint(ax, ay, z, radius, visitor)
            visitClosestClampedPoint(ax, ay, z + ridgeProbeOffset, radius, visitor)
            visitClosestClampedPoint(ax, ay, z - ridgeProbeOffset, radius, visitor)
        }

        private inline fun visitClosestClampedPoint(
            ax: Float,
            ay: Float,
            targetZ: Float,
            radius: Float,
            visitor: (Float, Float) -> Unit,
        ) {
            val local = worldToLocal(ax, ay, targetZ)
            val clx = local.x.coerceIn(-halfSx, halfSx)
            val cly = local.y.coerceIn(-halfSy, halfSy)
            val clz = local.z.coerceIn(-halfSz, halfSz)
            val worldClosestX = x + axisX.x * clx + axisY.x * cly + axisZ.x * clz
            val worldClosestY = y + axisX.y * clx + axisY.y * cly + axisZ.y * clz
            val clampedX = worldClosestX.coerceIn(ax - radius, ax + radius)
            val clampedY = worldClosestY.coerceIn(ay - radius, ay + radius)
            visitor(clampedX, clampedY)
        }

        private fun isSeparatedOnUnitAxis(
            dx: Float,
            dy: Float,
            dz: Float,
            nx: Float,
            ny: Float,
            nz: Float,
            aX: Float,
            aY: Float,
            aZ: Float,
            boxRadius: Float,
        ): Boolean {
            val dist = abs(dx * nx + dy * ny + dz * nz)
            val rAvatar = abs(nx) * aX + abs(ny) * aY + abs(nz) * aZ
            return dist >= rAvatar + boxRadius - SEPARATION_SLOP
        }

        private fun isSeparatedOnCrossAxis(
            dx: Float,
            dy: Float,
            dz: Float,
            lx: Float,
            ly: Float,
            lz: Float,
            aX: Float,
            aY: Float,
            aZ: Float,
        ): Boolean {
            val lenSq = lx * lx + ly * ly + lz * lz
            if (lenSq < 1e-10f) return false
            val dist = abs(dx * lx + dy * ly + dz * lz)
            val rAvatar = abs(lx) * aX + abs(ly) * aY + abs(lz) * aZ
            val rBox = abs(axisX.x * lx + axisX.y * ly + axisX.z * lz) * halfSx +
                abs(axisY.x * lx + axisY.y * ly + axisY.z * lz) * halfSy +
                abs(axisZ.x * lx + axisZ.y * ly + axisZ.z * lz) * halfSz
            return dist >= rAvatar + rBox - SEPARATION_SLOP * sqrt(lenSq)
        }
    }

    data class AvatarPhysicsState(
        val x: Float,
        val y: Float,
        val z: Float,
        val vx: Float = 0f,
        val vy: Float = 0f,
        val vz: Float = 0f,
        val yaw: Float = 0f,
        val angularVelZ: Float = 0f,
        val flying: Boolean = false,
        val grounded: Boolean = true,
        val crouching: Boolean = false,
        val seatedOnLocalId: Long = 0L,
        val sittingOnGround: Boolean = false,
        val standX: Float = x,
        val standY: Float = y,
        val standZ: Float = z,
        val sitLocalX: Float = 0f,
        val sitLocalY: Float = 0f,
        val sitLocalZ: Float = 0f,
        val supportHeight: Float = 0f,
        val sitLocalRotation: Quat = Quat.IDENTITY,
    ) {
        val isSeated: Boolean get() = seatedOnLocalId != 0L || sittingOnGround
        val halfHeight: Float
            get() = when {
                sittingOnGround -> SIT_GROUND_HALF_HEIGHT
                crouching -> CROUCH_HALF_HEIGHT
                else -> STANDING_HALF_HEIGHT
            }
    }

    data class AvatarControlInput(
        val controlFlags: Long = 0L,
        val alwaysRun: Boolean = false,
    )

    /** Returns true if an avatar box centered at ([x], [y], [z]) intersects any [PrimCollider] OBB. */
    fun intersectsAnyCollider(
        x: Float,
        y: Float,
        z: Float,
        halfHeight: Float = STANDING_HALF_HEIGHT,
        colliders: List<PrimCollider>,
    ): Boolean = colliders.any { c -> c.intersectsAvatar(x, y, z, halfHeight) }

    /** Default parent-local Z offset placing a seated avatar on top of [prim]. */
    fun defaultSitOffsetZ(prim: PrimCollider): Float = prim.sz * 0.5f + DEFAULT_SIT_CLEARANCE

    /** Compute parent-local seated rotation so `primRotation * sitLocalRotation` yields world [worldYaw]. */
    fun sitLocalRotationFor(primRotation: Quat, worldYaw: Float): Quat {
        val primRot = primRotation.normalized()
        val worldRot = Quat.aroundZ(Messages.wrapAngle(worldYaw))
        return (primRot.inverse() * worldRot).normalized()
    }

    /** Transition an avatar into seated state parented to [prim]. */
    fun sitOnPrim(
        state: AvatarPhysicsState,
        prim: PrimCollider,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
    ): AvatarPhysicsState {
        val hasCustomOffset = offsetX != 0f || offsetY != 0f || offsetZ != 0f
        val localX = if (hasCustomOffset) offsetX else 0f
        val localY = if (hasCustomOffset) offsetY else 0f
        val localZ = if (hasCustomOffset) offsetZ else defaultSitOffsetZ(prim)
        val primRot = prim.normalizedRotation
        val worldOffset = primRot.rotate(Vec3(localX, localY, localZ))
        val sitLocalRotation = sitLocalRotationFor(primRot, state.yaw)
        val savedStandX = if (state.isSeated) state.standX else state.x
        val savedStandY = if (state.isSeated) state.standY else state.y
        val savedStandZ = if (state.isSeated) state.standZ else state.z
        val sitX = prim.x + worldOffset.x
        val sitY = prim.y + worldOffset.y
        val sitZ = prim.z + worldOffset.z
        val sitSupportHeight = prim.sampleVerticalColumn(sitX, sitY)?.topZ ?: prim.maxZ
        return state.copy(
            x = sitX,
            y = sitY,
            z = sitZ,
            vx = 0f,
            vy = 0f,
            vz = 0f,
            angularVelZ = 0f,
            flying = false,
            grounded = true,
            crouching = false,
            seatedOnLocalId = prim.localId,
            sittingOnGround = false,
            standX = savedStandX,
            standY = savedStandY,
            standZ = savedStandZ,
            sitLocalX = localX,
            sitLocalY = localY,
            sitLocalZ = localZ,
            sitLocalRotation = sitLocalRotation,
            supportHeight = sitSupportHeight,
        )
    }

    /** Advance avatar physics state by [dt] seconds under [input] against [colliders] and flat [terrainHeight]. */
    fun step(
        state: AvatarPhysicsState,
        input: AvatarControlInput,
        colliders: List<PrimCollider>,
        terrainHeight: Float,
        dt: Float = FIXED_DT,
    ): AvatarPhysicsState {
        if (!dt.isFinite() || dt <= 0f) return state
        val flags = input.controlFlags

        // 1. Handle STAND_UP first so seated avatars can always stand.
        if ((flags and AgentControl.STAND_UP) != 0L && state.isSeated) {
            val baseX = (if (state.seatedOnLocalId != 0L) state.standX else state.x).coerceIn(REGION_MIN, REGION_MAX)
            val baseY = (if (state.seatedOnLocalId != 0L) state.standY else state.y).coerceIn(REGION_MIN, REGION_MAX)
            val supportRefZ = if (state.seatedOnLocalId != 0L) state.standZ else state.z
            val supportRefHalfH = if (state.seatedOnLocalId != 0L) STANDING_HALF_HEIGHT else state.halfHeight
            val supportHeight = computeSupportHeight(baseX, baseY, supportRefZ, supportRefHalfH, terrainHeight, colliders)
            val ceilingHeight = computeCeilingHeight(baseX, baseY, supportHeight + VERTICAL_OVERLAP_EPSILON, 0f, colliders)
            val minStandZ = supportHeight + STANDING_HALF_HEIGHT
            val canStand = supportHeight + 2f * STANDING_HALF_HEIGHT <= ceilingHeight
            val canCrouch = supportHeight + 2f * CROUCH_HALF_HEIGHT <= ceilingHeight
            val crouchingAfterStand: Boolean
            val baseZ: Float
            val groundedAfterStand: Boolean
            if (canStand) {
                crouchingAfterStand = false
                val ceilingZ = max(minStandZ, ceilingHeight - STANDING_HALF_HEIGHT)
                baseZ = max(state.standZ, minStandZ).coerceAtMost(ceilingZ).coerceAtMost(MAX_ALTITUDE)
                groundedAfterStand = baseZ <= minStandZ + 0.01f
            } else if (canCrouch) {
                crouchingAfterStand = true
                baseZ = (supportHeight + CROUCH_HALF_HEIGHT).coerceAtMost(MAX_ALTITUDE)
                groundedAfterStand = true
            } else {
                crouchingAfterStand = true
                baseZ = min(minStandZ, max(supportHeight, ceilingHeight - CROUCH_HALF_HEIGHT)).coerceAtMost(MAX_ALTITUDE)
                groundedAfterStand = true
            }
            return state.copy(
                x = baseX,
                y = baseY,
                z = baseZ,
                vx = 0f,
                vy = 0f,
                vz = 0f,
                angularVelZ = 0f,
                flying = false,
                grounded = groundedAfterStand,
                crouching = crouchingAfterStand,
                seatedOnLocalId = 0L,
                sittingOnGround = false,
                standX = baseX,
                standY = baseY,
                standZ = baseZ,
                sitLocalX = 0f,
                sitLocalY = 0f,
                sitLocalZ = 0f,
                sitLocalRotation = Quat.IDENTITY,
                supportHeight = supportHeight,
            )
        }

        // 2. Handle SIT_ON_GROUND when grounded and not flying.
        if ((flags and AgentControl.SIT_ON_GROUND) != 0L &&
            !state.isSeated &&
            state.grounded &&
            !state.flying &&
            (flags and AgentControl.FLY) == 0L
        ) {
            val supportHeight = computeSupportHeight(state.x, state.y, state.z, state.halfHeight, terrainHeight, colliders)
            val groundSitZ = supportHeight + SIT_GROUND_HALF_HEIGHT
            return state.copy(
                z = groundSitZ,
                vx = 0f,
                vy = 0f,
                vz = 0f,
                angularVelZ = 0f,
                flying = false,
                grounded = true,
                crouching = false,
                seatedOnLocalId = 0L,
                sittingOnGround = true,
                standX = state.x,
                standY = state.y,
                standZ = max(state.z, supportHeight + STANDING_HALF_HEIGHT),
                sitLocalX = 0f,
                sitLocalY = 0f,
                sitLocalZ = 0f,
                sitLocalRotation = Quat.IDENTITY,
                supportHeight = supportHeight,
            )
        }

        // 3. While seated, locomotion is locked until STAND_UP.
        if (state.isSeated) {
            return if (state.vx != 0f || state.vy != 0f || state.vz != 0f || state.angularVelZ != 0f) {
                state.copy(vx = 0f, vy = 0f, vz = 0f, angularVelZ = 0f)
            } else {
                state
            }
        }

        // 4. Integrate turn-rate yaw from TURN_LEFT / TURN_RIGHT / YAW_POS / YAW_NEG.
        val turnLeft = (flags and (AgentControl.TURN_LEFT or AgentControl.YAW_POS)) != 0L
        val turnRight = (flags and (AgentControl.TURN_RIGHT or AgentControl.YAW_NEG)) != 0L
        val turnDir = (if (turnLeft) 1f else 0f) - (if (turnRight) 1f else 0f)
        val angularVelZ = turnDir * TURN_RATE_RAD_PER_SEC
        val yaw = if (turnDir != 0f) {
            Messages.wrapAngle(state.yaw + angularVelZ * dt)
        } else {
            state.yaw
        }

        // 5. Decode directional controls.
        val forward = (if ((flags and (AgentControl.AT_POS or AgentControl.NUDGE_AT_POS)) != 0L) 1f else 0f) -
            (if ((flags and (AgentControl.AT_NEG or AgentControl.NUDGE_AT_NEG)) != 0L) 1f else 0f)
        val strafe = (if ((flags and (AgentControl.LEFT_POS or AgentControl.NUDGE_LEFT_POS)) != 0L) 1f else 0f) -
            (if ((flags and (AgentControl.LEFT_NEG or AgentControl.NUDGE_LEFT_NEG)) != 0L) 1f else 0f)
        val up = (if ((flags and (AgentControl.UP_POS or AgentControl.NUDGE_UP_POS)) != 0L) 1f else 0f) -
            (if ((flags and (AgentControl.UP_NEG or AgentControl.NUDGE_UP_NEG)) != 0L) 1f else 0f)
        val flying = (flags and AgentControl.FLY) != 0L
        val fast = input.alwaysRun ||
            (flags and (AgentControl.FAST_AT or AgentControl.FAST_LEFT or AgentControl.FAST_UP)) != 0L

        // Normalize diagonal horizontal input so strafing + forward doesn't exceed max speed.
        val inputMag = hypot(forward, strafe)
        val normForward = if (inputMag > 1f) forward / inputMag else forward
        val normStrafe = if (inputMag > 1f) strafe / inputMag else strafe

        val cosY = cos(yaw)
        val sinY = sin(yaw)
        val worldDirX = normForward * cosY - normStrafe * sinY
        val worldDirY = normForward * sinY + normStrafe * cosY

        val prevHalfH = state.halfHeight
        var grounded = state.grounded
        var crouching = state.crouching
        var vz = state.vz
        var wantCrouch = false

        if (flying) {
            grounded = false
            crouching = false
            vz = up * FLY_VERTICAL_SPEED
        } else {
            val wantJump = (flags and (AgentControl.UP_POS or AgentControl.NUDGE_UP_POS)) != 0L
            wantCrouch = (flags and (AgentControl.UP_NEG or AgentControl.NUDGE_UP_NEG)) != 0L
            if (grounded) {
                val mustStayCrouched = if (state.crouching && !wantCrouch) {
                    val currentSupport = computeSupportHeight(state.x, state.y, state.z, prevHalfH, terrainHeight, colliders)
                    val currentCeiling = computeCeilingHeight(state.x, state.y, state.z, prevHalfH, colliders)
                    currentSupport + 2f * STANDING_HALF_HEIGHT > currentCeiling
                } else {
                    false
                }
                if (wantJump && !mustStayCrouched) {
                    vz = JUMP_VELOCITY
                    grounded = false
                    crouching = false
                } else {
                    crouching = wantCrouch || mustStayCrouched
                    vz = 0f
                }
            } else {
                crouching = false
                vz = (vz - GRAVITY * dt).coerceAtLeast(-MAX_FALL_SPEED)
            }
        }

        val speed = when {
            flying -> if (fast) FAST_FLY_SPEED else FLY_SPEED
            crouching -> CROUCH_SPEED
            fast -> RUN_SPEED
            else -> WALK_SPEED
        }
        var vx = worldDirX * speed
        var vy = worldDirY * speed

        var halfH = if (crouching) CROUCH_HALF_HEIGHT else STANDING_HALF_HEIGHT
        val collisionZ = if (state.grounded) state.z + (halfH - prevHalfH) else state.z

        // 6. Horizontal integration with axis-sliding AABB fast-path or OBB MTV sliding collision resolution.
        var x = state.x + vx * dt
        var y = state.y
        val horizStepDist = hypot(vx * dt, vy * dt)
        val feetZBeforeStep = state.z - prevHalfH
        val travelVx = vx
        val travelVy = vy

        if (colliders.all { it.isAxisAligned }) {
            // Resolve X axis first.
            var hitX = false
            for (c in colliders) {
                if (!verticalOverlaps(collisionZ, halfH, c)) continue
                if (horizontalOverlaps(x, y, c)) {
                    x = resolveAxis(state.x, x, travelVx, c.minX, c.maxX)
                    hitX = true
                }
            }
            if (hitX) {
                vx = 0f
            }
            val clampedX = x.coerceIn(REGION_MIN, REGION_MAX)
            if (clampedX != x) {
                x = clampedX
                vx = 0f
            }

            // Resolve Y axis second (allows sliding along X-blocked faces and vice versa).
            y = state.y + vy * dt
            var hitY = false
            for (c in colliders) {
                if (!verticalOverlaps(collisionZ, halfH, c)) continue
                if (horizontalOverlaps(x, y, c)) {
                    y = resolveAxis(state.y, y, travelVy, c.minY, c.maxY)
                    hitY = true
                }
            }
            if (hitY) {
                vy = 0f
            }
            val clampedY = y.coerceIn(REGION_MIN, REGION_MAX)
            if (clampedY != y) {
                y = clampedY
                vy = 0f
            }
        } else {
            y = state.y + vy * dt
            for (iter in 0 until MAX_HORIZONTAL_RESOLVE_ITERS) {
                var resolvedAny = false
                for (i in colliders.indices) {
                    val c = colliders[i]
                    if (!c.overlapsBroadphase(
                            x,
                            y,
                            collisionZ,
                            AVATAR_RADIUS,
                            AVATAR_RADIUS,
                            max(0f, halfH - VERTICAL_OVERLAP_EPSILON),
                        )
                    ) {
                        continue
                    }
                    if (!flying) {
                        val ramp = c.walkableTopSurfaceOverFootprint(x, y, AVATAR_RADIUS)
                        if (ramp != null && ramp.topNormalZ < FLAT_NORMAL_Z_THRESHOLD) {
                            val stepUpTol = rampStepUpTolerance(ramp.topNormalZ, horizStepDist)
                            if (feetZBeforeStep >= ramp.topZ - stepUpTol) {
                                continue
                            }
                        }
                    }
                    val mtv = c.horizontalPushOut(
                        ax = x,
                        ay = y,
                        az = collisionZ,
                        halfHeight = halfH,
                        oldX = state.x,
                        oldY = state.y,
                        oldZ = collisionZ,
                        verticalShrink = VERTICAL_OVERLAP_EPSILON,
                        travelVx = travelVx,
                        travelVy = travelVy,
                    ) ?: continue
                    x += mtv.pushX
                    y += mtv.pushY
                    val inwardSpeed = vx * mtv.normalX + vy * mtv.normalY
                    if (inwardSpeed < 0f) {
                        vx -= inwardSpeed * mtv.normalX
                        vy -= inwardSpeed * mtv.normalY
                    }
                    resolvedAny = true
                }
                if (!resolvedAny) break
            }
            val clampedX = x.coerceIn(REGION_MIN, REGION_MAX)
            if (clampedX != x) {
                x = clampedX
                vx = 0f
            }
            val clampedY = y.coerceIn(REGION_MIN, REGION_MAX)
            if (clampedY != y) {
                y = clampedY
                vy = 0f
            }
        }

        // 7. Vertical integration, prim-top support, ceiling clamping, and terrain landing.
        val supportHeight = computeSupportHeight(x, y, state.z, prevHalfH, terrainHeight, colliders, horizStepDist)
        val ceilingHeight = computeCeilingHeight(x, y, state.z, prevHalfH, colliders)
        if (!flying && grounded && !wantCrouch && (state.crouching || crouching)) {
            crouching = supportHeight + 2f * STANDING_HALF_HEIGHT > ceilingHeight
            halfH = if (crouching) CROUCH_HALF_HEIGHT else STANDING_HALF_HEIGHT
        }
        val floorZ = supportHeight + halfH
        val ceilingZ = max(floorZ, ceilingHeight - halfH)
        var z: Float
        if (flying) {
            val nextZ = state.z + vz * dt
            z = nextZ.coerceIn(floorZ, ceilingZ)
            if (z <= floorZ && vz < 0f) vz = 0f
            if (nextZ >= ceilingZ && vz > 0f) {
                z = ceilingZ
                vz = 0f
            }
            grounded = false
        } else if (grounded) {
            // Check if the avatar walked off an elevated prim top.
            if (state.z - prevHalfH > floorZ - halfH + 0.05f) {
                grounded = false
                vz = (-GRAVITY * dt).coerceAtLeast(-MAX_FALL_SPEED)
                z = max(state.z + vz * dt, floorZ)
                if (z <= floorZ) {
                    z = floorZ
                    vz = 0f
                    grounded = true
                }
            } else {
                z = floorZ
                vz = 0f
            }
        } else {
            val nextZ = state.z + vz * dt
            if (vz <= 0f && nextZ <= floorZ) {
                z = floorZ
                vz = 0f
                grounded = true
            } else if (vz > 0f && nextZ >= ceilingZ) {
                z = ceilingZ
                vz = 0f
                grounded = false
            } else if (nextZ > MAX_ALTITUDE) {
                z = MAX_ALTITUDE
                vz = 0f
            } else {
                z = nextZ
                grounded = false
            }
        }

        return state.copy(
            x = x,
            y = y,
            z = z,
            vx = vx,
            vy = vy,
            vz = vz,
            yaw = yaw,
            angularVelZ = angularVelZ,
            flying = flying,
            grounded = grounded,
            crouching = crouching,
            standX = x,
            standY = y,
            standZ = z,
            supportHeight = supportHeight,
        )
    }

    private fun isCardinalAxis(v: Vec3): Boolean = max(abs(v.x), max(abs(v.y), abs(v.z))) >= 0.9999f

    private fun verticalOverlaps(z: Float, halfH: Float, c: PrimCollider): Boolean {
        val aMinZ = z - halfH
        val aMaxZ = z + halfH
        return aMaxZ > c.minZ + VERTICAL_OVERLAP_EPSILON && aMinZ < c.maxZ - VERTICAL_OVERLAP_EPSILON
    }

    private fun horizontalOverlaps(x: Float, y: Float, c: PrimCollider): Boolean = (x + AVATAR_RADIUS) > c.minX && (x - AVATAR_RADIUS) < c.maxX &&
        (y + AVATAR_RADIUS) > c.minY && (y - AVATAR_RADIUS) < c.maxY

    private fun resolveAxis(oldPos: Float, newPos: Float, vel: Float, cMin: Float, cMax: Float): Float = when {
        vel > 0f -> min(newPos, cMin - AVATAR_RADIUS)

        vel < 0f -> max(newPos, cMax + AVATAR_RADIUS)

        else -> {
            val pushNeg = abs(oldPos - (cMin - AVATAR_RADIUS))
            val pushPos = abs(oldPos - (cMax + AVATAR_RADIUS))
            if (pushNeg <= pushPos) cMin - AVATAR_RADIUS else cMax + AVATAR_RADIUS
        }
    }

    private fun rampStepUpTolerance(topNormalZ: Float, horizStepDist: Float): Float {
        if (topNormalZ >= FLAT_NORMAL_Z_THRESHOLD) return VERTICAL_OVERLAP_EPSILON
        val sinSlope = sqrt(max(0f, 1f - topNormalZ * topNormalZ))
        val tanSlope = sinSlope / topNormalZ
        return min(MAX_RAMP_STEP_UP, VERTICAL_OVERLAP_EPSILON + (AVATAR_RADIUS + horizStepDist) * tanSlope)
    }

    /** Highest top surface Z across all colliders whose rotated OBB overlaps the avatar footprint at ([x], [y]). */
    fun highestTopSurfaceHeight(
        x: Float,
        y: Float,
        terrainHeight: Float,
        colliders: List<PrimCollider>,
    ): Float {
        var highestTop = terrainHeight
        for (i in colliders.indices) {
            val topZ = colliders[i].topSurfaceOverFootprint(x, y, AVATAR_RADIUS) ?: continue
            highestTop = max(highestTop, topZ)
        }
        return highestTop
    }

    /** Highest walkable floor surface (terrain or rotated top face of any prim currently under the avatar's feet). */
    fun computeSupportHeight(
        x: Float,
        y: Float,
        currentZ: Float,
        currentHalfH: Float,
        terrainHeight: Float,
        colliders: List<PrimCollider>,
        horizStepDist: Float = 0f,
    ): Float {
        var support = terrainHeight
        val feetZ = currentZ - currentHalfH
        for (i in colliders.indices) {
            val c = colliders[i]
            val surface = c.walkableTopSurfaceOverFootprint(x, y, AVATAR_RADIUS) ?: continue
            val stepUpTol = rampStepUpTolerance(surface.topNormalZ, horizStepDist)
            if (feetZ >= surface.topZ - stepUpTol) {
                support = max(support, surface.topZ)
            }
        }
        return support
    }

    /** Lowest overhead ceiling surface (rotated bottom face of any prim currently above the avatar's head), or [MAX_ALTITUDE]. */
    fun computeCeilingHeight(
        x: Float,
        y: Float,
        currentZ: Float,
        currentHalfH: Float,
        colliders: List<PrimCollider>,
    ): Float {
        var ceiling = MAX_ALTITUDE
        val headZ = currentZ + currentHalfH
        for (i in colliders.indices) {
            val c = colliders[i]
            val bottomZ = c.bottomSurfaceOverFootprint(x, y, AVATAR_RADIUS) ?: continue
            if (headZ <= bottomZ + VERTICAL_OVERLAP_EPSILON) {
                ceiling = min(ceiling, bottomZ)
            }
        }
        return ceiling
    }
}
