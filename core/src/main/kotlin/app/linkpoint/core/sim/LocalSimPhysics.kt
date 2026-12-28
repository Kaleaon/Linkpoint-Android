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

/**
 * Pure-Kotlin fixed-rate avatar physics step module for [LocalGridServer].
 *
 * Integrates walk, run, strafe, fly, turn-rate yaw, jump, crouch, continuous gravity,
 * sit/stand state, oriented bounding box (OBB) prim collisions with rotated AABB broadphase,
 * and region boundary clamping using a fixed tick interval [FIXED_DT] so avatar motion
 * is independent of UDP packet rate.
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
    private const val MAX_FLAT_STEP_HEIGHT: Float = 0.30f
    private const val MAX_RAMP_STEP_HEIGHT: Float = 0.35f
    private const val MIN_WALKABLE_NORMAL_Z: Float = 0.65f
    private const val FLAT_NORMAL_Z_THRESHOLD: Float = 0.999f
    private const val SEPARATION_SLOP: Float = 1e-5f
    private const val FOOTPRINT_INSET: Float = 1e-5f
    private const val HORIZONTAL_SOLVER_ITERATIONS: Int = 3

    data class SurfaceSample(
        val bottomZ: Float,
        val topZ: Float,
        val bottomNormalZ: Float,
        val topNormalZ: Float,
    )

    data class FootprintSurface(
        val highestTopZ: Float,
        val lowestBottomZ: Float,
        val hasWalkableTop: Boolean,
        val highestWalkableTopZ: Float,
        val walkableTopNormalZ: Float,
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
        val normalizedRotation: Quat = if (
            rotation.x.isFinite() &&
            rotation.y.isFinite() &&
            rotation.z.isFinite() &&
            rotation.w.isFinite()
        ) {
            rotation.normalized()
        } else {
            Quat.IDENTITY
        }
        val inverseRotation: Quat = normalizedRotation.inverse()

        val halfSx: Float = abs(sx) * 0.5f
        val halfSy: Float = abs(sy) * 0.5f
        val halfSz: Float = abs(sz) * 0.5f

        val axisX: Vec3 = normalizedRotation.rotate(Vec3(1f, 0f, 0f))
        val axisY: Vec3 = normalizedRotation.rotate(Vec3(0f, 1f, 0f))
        val axisZ: Vec3 = normalizedRotation.rotate(Vec3(0f, 0f, 1f))

        val aabbHalfX: Float = abs(axisX.x) * halfSx + abs(axisY.x) * halfSy + abs(axisZ.x) * halfSz
        val aabbHalfY: Float = abs(axisX.y) * halfSx + abs(axisY.y) * halfSy + abs(axisZ.y) * halfSz
        val aabbHalfZ: Float = abs(axisX.z) * halfSx + abs(axisY.z) * halfSy + abs(axisZ.z) * halfSz

        val minX: Float = x - aabbHalfX
        val maxX: Float = x + aabbHalfX
        val minY: Float = y - aabbHalfY
        val maxY: Float = y + aabbHalfY
        val minZ: Float = z - aabbHalfZ
        val maxZ: Float = z + aabbHalfZ

        private val topVertexOffsetX: Float = (if (axisX.z >= 0f) axisX.x else -axisX.x) * halfSx +
            (if (axisY.z >= 0f) axisY.x else -axisY.x) * halfSy +
            (if (axisZ.z >= 0f) axisZ.x else -axisZ.x) * halfSz
        private val topVertexOffsetY: Float = (if (axisX.z >= 0f) axisX.y else -axisX.y) * halfSx +
            (if (axisY.z >= 0f) axisY.y else -axisY.y) * halfSy +
            (if (axisZ.z >= 0f) axisZ.y else -axisZ.y) * halfSz

        /** Transform a world-space point into this prim's local coordinate frame. */
        fun worldToLocal(px: Float, py: Float, pz: Float): Vec3 = inverseRotation.rotate(Vec3(px - x, py - y, pz - z))

        /** Transform a prim-local point into world coordinates. */
        fun localToWorld(lx: Float, ly: Float, lz: Float): Vec3 {
            val rotated = normalizedRotation.rotate(Vec3(lx, ly, lz))
            return Vec3(x + rotated.x, y + rotated.y, z + rotated.z)
        }

        /** Broadphase rotated-AABB overlap test against an avatar AABB centered at ([ax], [ay], [az]). */
        fun intersectsAabb(ax: Float, ay: Float, az: Float, halfHeight: Float = STANDING_HALF_HEIGHT): Boolean = (ax + AVATAR_RADIUS) > minX &&
            (ax - AVATAR_RADIUS) < maxX &&
            (ay + AVATAR_RADIUS) > minY &&
            (ay - AVATAR_RADIUS) < maxY &&
            (az + halfHeight) > minZ &&
            (az - halfHeight) < maxZ

        /** Broadphase horizontal AABB overlap test against an avatar footprint centered at ([ax], [ay]). */
        fun intersectsHorizontalAabb(ax: Float, ay: Float): Boolean = (ax + AVATAR_RADIUS) > minX &&
            (ax - AVATAR_RADIUS) < maxX &&
            (ay + AVATAR_RADIUS) > minY &&
            (ay - AVATAR_RADIUS) < maxY

        /**
         * Exact OBB vs avatar AABB intersection test using rotated AABB broadphase followed by
         * 15-axis 3D Separating Axis Theorem (SAT).
         */
        fun intersectsAvatar(ax: Float, ay: Float, az: Float, halfHeight: Float = STANDING_HALF_HEIGHT): Boolean {
            if (!intersectsAabb(ax, ay, az, halfHeight)) return false
            val dx = ax - x
            val dy = ay - y
            val dz = az - z

            // 3 OBB local axes.
            if (isSeparatedOnAxis(dx, dy, dz, axisX.x, axisX.y, axisX.z, halfHeight, halfSx)) return false
            if (isSeparatedOnAxis(dx, dy, dz, axisY.x, axisY.y, axisY.z, halfHeight, halfSy)) return false
            if (isSeparatedOnAxis(dx, dy, dz, axisZ.x, axisZ.y, axisZ.z, halfHeight, halfSz)) return false

            // 9 cross-product axes (world axes x OBB axes).
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisX.z, axisX.y, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisY.z, axisY.y, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, 0f, -axisZ.z, axisZ.y, halfHeight)) return false

            if (isSeparatedOnCrossAxis(dx, dy, dz, axisX.z, 0f, -axisX.x, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, axisY.z, 0f, -axisY.x, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, axisZ.z, 0f, -axisZ.x, halfHeight)) return false

            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisX.y, axisX.x, 0f, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisY.y, axisY.x, 0f, halfHeight)) return false
            if (isSeparatedOnCrossAxis(dx, dy, dz, -axisZ.y, axisZ.x, 0f, halfHeight)) return false

            return true
        }

        /**
         * Compute the minimum horizontal translation vector `(pushX, pushY, 0)` that separates an
         * intersecting avatar AABB at ([ax], [ay], [az]) from this OBB, or `null` if not intersecting.
         *
         * When [travelVx]/[travelVy] are supplied and the avatar already overlapped on a separating
         * axis at `(prevX, prevY)`, resolution pushes opposite to the travel velocity (to the entry
         * face) rather than snapping forward into adjacent colliders. When [accumPushX]/[accumPushY]
         * are non-zero from earlier colliders in the same tick, axes that do not oppose the
         * accumulated push are preferred to avoid oscillation in pinched corners.
         */
        fun horizontalMtv(
            ax: Float,
            ay: Float,
            prevX: Float,
            prevY: Float,
            az: Float,
            halfHeight: Float,
            travelVx: Float = 0f,
            travelVy: Float = 0f,
            accumPushX: Float = 0f,
            accumPushY: Float = 0f,
        ): Vec3? {
            if (!intersectsAabb(ax, ay, az, halfHeight)) return null
            val dx = ax - x
            val dy = ay - y
            val dz = az - z
            val prevDx = prevX - x
            val prevDy = prevY - y

            var bestPushDist = Float.POSITIVE_INFINITY
            var bestPushDirX = 0f
            var bestPushDirY = 0f
            var bestOpposesAccum = true
            val hasAccumPush = accumPushX * accumPushX + accumPushY * accumPushY > 1e-8f

            fun testAxis(lx: Float, ly: Float, lz: Float, fixedRb: Float? = null): Boolean {
                val lenSq = lx * lx + ly * ly + lz * lz
                if (lenSq < 1e-8f) return true
                val invLen = 1f / kotlin.math.sqrt(lenSq)
                val nx = lx * invLen
                val ny = ly * invLen
                val nz = lz * invLen
                val s = dx * nx + dy * ny + dz * nz
                val ra = AVATAR_RADIUS * abs(nx) + AVATAR_RADIUS * abs(ny) + halfHeight * abs(nz)
                val rb = fixedRb ?: (
                    halfSx * abs(axisX.x * nx + axisX.y * ny + axisX.z * nz) +
                        halfSy * abs(axisY.x * nx + axisY.y * ny + axisY.z * nz) +
                        halfSz * abs(axisZ.x * nx + axisZ.y * ny + axisZ.z * nz)
                    )
                val pen = (ra + rb) - abs(s)
                if (pen <= 0f) return false

                val horizLen = hypot(nx, ny)
                if (horizLen > 1e-4f) {
                    val prevS = prevDx * nx + prevDy * ny + dz * nz
                    val velDot = travelVx * nx + travelVy * ny
                    val sign = when {
                        abs(prevS) >= ra + rb - 1e-4f -> if (prevS >= 0f) 1f else -1f
                        abs(velDot) > 1e-4f -> if (velDot > 0f) -1f else 1f
                        abs(s) >= 1e-6f -> if (s >= 0f) 1f else -1f
                        else -> if (prevS >= 0f) 1f else -1f
                    }
                    val pushDist = ((ra + rb) - sign * s) / horizLen
                    val dirX = sign * (nx / horizLen)
                    val dirY = sign * (ny / horizLen)
                    val opposesAccum = hasAccumPush && (dirX * accumPushX + dirY * accumPushY < -1e-4f)
                    val isBetter = when {
                        !opposesAccum && bestOpposesAccum -> true
                        opposesAccum && !bestOpposesAccum -> false
                        else -> pushDist < bestPushDist
                    }
                    if (isBetter) {
                        bestPushDist = pushDist
                        bestPushDirX = dirX
                        bestPushDirY = dirY
                        bestOpposesAccum = opposesAccum
                    }
                }
                return true
            }

            // 3 world axes.
            if (!testAxis(1f, 0f, 0f, aabbHalfX)) return null
            if (!testAxis(0f, 1f, 0f, aabbHalfY)) return null
            if (!testAxis(0f, 0f, 1f, aabbHalfZ)) return null

            // 3 OBB local axes.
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

            if (!bestPushDist.isFinite()) return null
            val mag = bestPushDist + SEPARATION_SLOP
            return Vec3(bestPushDirX * mag, bestPushDirY * mag, 0f)
        }

        /**
         * Intersect a vertical line at world `(px, py)` with this OBB using the slab method.
         * Returns the bottom and top surface Z coordinates along with the Z component of each face's
         * outward world normal, or `null` if the vertical line misses the OBB.
         */
        fun verticalSurfaceAt(px: Float, py: Float): SurfaceSample? {
            val relX = px - x
            val relY = py - y
            // Local coordinates of (px, py, z) - center = (relX, relY, 0) + t * (0, 0, 1) where t = z - center.z.
            val p0x = relX * axisX.x + relY * axisX.y
            val p0y = relX * axisY.x + relY * axisY.y
            val p0z = relX * axisZ.x + relY * axisZ.y
            val dx = axisX.z
            val dy = axisY.z
            val dz = axisZ.z

            var tMin = Float.NEGATIVE_INFINITY
            var tMax = Float.POSITIVE_INFINITY
            var bottomNormalZ = -1f
            var topNormalZ = 1f

            fun clipSlab(p0: Float, d: Float, halfExtent: Float): Boolean {
                if (abs(d) < 1e-6f) {
                    return abs(p0) <= halfExtent + 1e-6f
                }
                val invD = 1f / d
                var t1 = (-halfExtent - p0) * invD
                var t2 = (halfExtent - p0) * invD
                if (t1 > t2) {
                    val tmp = t1
                    t1 = t2
                    t2 = tmp
                }
                if (t1 > tMin + 1e-4f || (abs(t1 - tMin) <= 1e-4f && -abs(d) < bottomNormalZ)) {
                    tMin = t1
                    bottomNormalZ = -abs(d)
                }
                if (t2 < tMax - 1e-4f || (abs(t2 - tMax) <= 1e-4f && abs(d) > topNormalZ)) {
                    tMax = t2
                    topNormalZ = abs(d)
                }
                return tMin <= tMax + 1e-6f
            }

            if (!clipSlab(p0x, dx, halfSx)) return null
            if (!clipSlab(p0y, dy, halfSy)) return null
            if (!clipSlab(p0z, dz, halfSz)) return null
            if (!tMin.isFinite() || !tMax.isFinite()) return null
            val clampedMin = min(tMin, tMax)
            val clampedMax = max(tMin, tMax)
            return SurfaceSample(
                bottomZ = z + clampedMin,
                topZ = z + clampedMax,
                bottomNormalZ = bottomNormalZ,
                topNormalZ = topNormalZ,
            )
        }

        /**
         * Sample this OBB's top and bottom surfaces across the avatar's horizontal footprint
         * centered at ([ax], [ay]). Returns `null` if the footprint does not overlap the OBB horizontally.
         */
        fun footprintSurfaceBounds(ax: Float, ay: Float): FootprintSurface? {
            if (!intersectsHorizontalAabb(ax, ay)) return null
            val r = max(0f, AVATAR_RADIUS - FOOTPRINT_INSET)
            var hitAny = false
            var highestTopZ = Float.NEGATIVE_INFINITY
            var lowestBottomZ = Float.POSITIVE_INFINITY
            var hasWalkableTop = false
            var highestWalkableTopZ = Float.NEGATIVE_INFINITY
            var walkableTopNormalZ = 0f
            var lowestBottomNormalZ = -1f

            fun sample(sx: Float, sy: Float) {
                val s = verticalSurfaceAt(sx, sy) ?: return
                hitAny = true
                if (s.topZ > highestTopZ) highestTopZ = s.topZ
                if (s.bottomZ < lowestBottomZ) {
                    lowestBottomZ = s.bottomZ
                    lowestBottomNormalZ = s.bottomNormalZ
                }
                if (s.topNormalZ >= MIN_WALKABLE_NORMAL_Z && s.topZ > highestWalkableTopZ) {
                    hasWalkableTop = true
                    highestWalkableTopZ = s.topZ
                    walkableTopNormalZ = s.topNormalZ
                }
            }

            sample(ax, ay)
            sample(ax - r, ay - r)
            sample(ax + r, ay - r)
            sample(ax - r, ay + r)
            sample(ax + r, ay + r)
            sample(ax - r, ay)
            sample(ax + r, ay)
            sample(ax, ay - r)
            sample(ax, ay + r)
            // Clamped prim center and top/bottom ridge vertices ensure thin prims and ramp peaks inside
            // the footprint are never missed.
            sample(x.coerceIn(ax - r, ax + r), y.coerceIn(ay - r, ay + r))
            sample((x + topVertexOffsetX).coerceIn(ax - r, ax + r), (y + topVertexOffsetY).coerceIn(ay - r, ay + r))
            sample((x - topVertexOffsetX).coerceIn(ax - r, ax + r), (y - topVertexOffsetY).coerceIn(ay - r, ay + r))

            if (!hitAny) return null
            val adjustedWalkableTopZ = if (hasWalkableTop && walkableTopNormalZ < FLAT_NORMAL_Z_THRESHOLD) {
                highestWalkableTopZ + SEPARATION_SLOP * 2f
            } else {
                highestWalkableTopZ
            }
            val adjustedBottomZ = if (abs(lowestBottomNormalZ) < FLAT_NORMAL_Z_THRESHOLD) {
                lowestBottomZ - SEPARATION_SLOP * 2f
            } else {
                lowestBottomZ
            }
            return FootprintSurface(
                highestTopZ = highestTopZ,
                lowestBottomZ = adjustedBottomZ,
                hasWalkableTop = hasWalkableTop,
                highestWalkableTopZ = adjustedWalkableTopZ,
                walkableTopNormalZ = walkableTopNormalZ,
            )
        }

        private fun isSeparatedOnAxis(
            dx: Float,
            dy: Float,
            dz: Float,
            nx: Float,
            ny: Float,
            nz: Float,
            halfHeight: Float,
            rb: Float,
        ): Boolean {
            val s = abs(dx * nx + dy * ny + dz * nz)
            val ra = AVATAR_RADIUS * abs(nx) + AVATAR_RADIUS * abs(ny) + halfHeight * abs(nz)
            return s >= ra + rb
        }

        private fun isSeparatedOnCrossAxis(
            dx: Float,
            dy: Float,
            dz: Float,
            lx: Float,
            ly: Float,
            lz: Float,
            halfHeight: Float,
        ): Boolean {
            val lenSq = lx * lx + ly * ly + lz * lz
            if (lenSq < 1e-8f) return false
            val s = abs(dx * lx + dy * ly + dz * lz)
            val ra = AVATAR_RADIUS * abs(lx) + AVATAR_RADIUS * abs(ly) + halfHeight * abs(lz)
            val rb = halfSx * abs(axisX.x * lx + axisX.y * ly + axisX.z * lz) +
                halfSy * abs(axisY.x * lx + axisY.y * ly + axisY.z * lz) +
                halfSz * abs(axisZ.x * lx + axisZ.y * ly + axisZ.z * lz)
            return s >= ra + rb + 1e-6f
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
        val clientDrivenYaw: Boolean = false,
    )

    /** Returns true if an avatar AABB centered at ([x], [y], [z]) intersects any [PrimCollider] OBB. */
    fun intersectsAnyCollider(
        x: Float,
        y: Float,
        z: Float,
        halfHeight: Float = STANDING_HALF_HEIGHT,
        colliders: List<PrimCollider>,
    ): Boolean = firstIntersectingCollider(x, y, z, halfHeight, colliders) != null

    /** Returns the first [PrimCollider] whose OBB intersects an avatar AABB centered at ([x], [y], [z]), or `null`. */
    fun firstIntersectingCollider(
        x: Float,
        y: Float,
        z: Float,
        halfHeight: Float = STANDING_HALF_HEIGHT,
        colliders: List<PrimCollider>,
    ): PrimCollider? {
        for (i in colliders.indices) {
            val c = colliders[i]
            if (c.intersectsAvatar(x, y, z, halfHeight)) return c
        }
        return null
    }

    /** Highest OBB top surface Z overlapping the avatar's horizontal footprint at ([x], [y]), or [terrainHeight]. */
    fun highestTopSurface(
        x: Float,
        y: Float,
        terrainHeight: Float,
        colliders: List<PrimCollider>,
    ): Float {
        var highest = terrainHeight
        for (i in colliders.indices) {
            val surface = colliders[i].footprintSurfaceBounds(x, y) ?: continue
            highest = max(highest, surface.highestTopZ)
        }
        return highest
    }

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
        val sitWorldX = prim.x + worldOffset.x
        val sitWorldY = prim.y + worldOffset.y
        val sitWorldZ = prim.z + worldOffset.z
        val sitSupportHeight = prim.verticalSurfaceAt(sitWorldX, sitWorldY)?.topZ ?: prim.maxZ
        return state.copy(
            x = sitWorldX,
            y = sitWorldY,
            z = sitWorldZ,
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

    /** Recompute seated world position and support height when the parent [prim] moves, rotates, or scales. */
    fun syncSeatedPrim(
        state: AvatarPhysicsState,
        prim: PrimCollider,
    ): AvatarPhysicsState {
        if (state.seatedOnLocalId != prim.localId) return state
        val worldPos = prim.localToWorld(state.sitLocalX, state.sitLocalY, state.sitLocalZ)
        val sitSupportHeight = prim.verticalSurfaceAt(worldPos.x, worldPos.y)?.topZ ?: prim.maxZ
        if (
            worldPos.x == state.x &&
            worldPos.y == state.y &&
            worldPos.z == state.z &&
            sitSupportHeight == state.supportHeight
        ) {
            return state
        }
        return state.copy(
            x = worldPos.x,
            y = worldPos.y,
            z = worldPos.z,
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
            val isPrimSeated = state.seatedOnLocalId != 0L
            val baseX = state.x.coerceIn(REGION_MIN, REGION_MAX)
            val baseY = state.y.coerceIn(REGION_MIN, REGION_MAX)
            val supportRefZ = if (isPrimSeated) max(state.z, state.supportHeight + DEFAULT_SIT_CLEARANCE) else state.z
            val supportRefHalfH = if (isPrimSeated) DEFAULT_SIT_CLEARANCE else state.halfHeight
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
                val targetStandZ = if (isPrimSeated) minStandZ else max(state.standZ, minStandZ)
                baseZ = targetStandZ.coerceAtMost(ceilingZ).coerceAtMost(MAX_ALTITUDE)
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

        // 4. Integrate turn-rate yaw from TURN_LEFT / TURN_RIGHT / YAW_POS / YAW_NEG unless client yaw drives rotation.
        val turnLeft = (flags and (AgentControl.TURN_LEFT or AgentControl.YAW_POS)) != 0L
        val turnRight = (flags and (AgentControl.TURN_RIGHT or AgentControl.YAW_NEG)) != 0L
        val turnDir = (if (turnLeft) 1f else 0f) - (if (turnRight) 1f else 0f)
        val angularVelZ = if (input.clientDrivenYaw) 0f else turnDir * TURN_RATE_RAD_PER_SEC
        val yaw = if (!input.clientDrivenYaw && turnDir != 0f) {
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
        val prevHalfH = state.halfHeight
        val mustStayCrouched = if (state.crouching) {
            val currentSupport = computeSupportHeight(state.x, state.y, state.z, prevHalfH, terrainHeight, colliders)
            val currentCeiling = computeCeilingHeight(state.x, state.y, state.z, prevHalfH, colliders)
            max(currentSupport, state.z - prevHalfH) + 2f * STANDING_HALF_HEIGHT > currentCeiling
        } else {
            false
        }
        val wantFly = (flags and AgentControl.FLY) != 0L
        val flying = wantFly && !mustStayCrouched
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
                if (wantJump && !mustStayCrouched) {
                    vz = JUMP_VELOCITY
                    grounded = false
                    crouching = false
                } else {
                    crouching = wantCrouch || mustStayCrouched
                    vz = 0f
                }
            } else {
                crouching = mustStayCrouched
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

        // 6. Horizontal integration with iterative OBB horizontal MTV collision resolution.
        val travelVx = vx
        val travelVy = vy
        var x = state.x + vx * dt
        var y = state.y + vy * dt
        val effectiveHalfH = max(0f, halfH - VERTICAL_OVERLAP_EPSILON)
        val feetZ = state.z - prevHalfH
        val canFlatStepUp = !flying && grounded && !crouching
        var accumPushX = 0f
        var accumPushY = 0f
        for (iteration in 0 until HORIZONTAL_SOLVER_ITERATIONS) {
            var resolvedAny = false
            for (i in colliders.indices) {
                val c = colliders[i]
                if (!c.intersectsAabb(x, y, collisionZ, effectiveHalfH)) continue
                val surface = c.footprintSurfaceBounds(x, y)
                if (surface != null && surface.hasWalkableTop) {
                    val isRamp = surface.walkableTopNormalZ < FLAT_NORMAL_Z_THRESHOLD
                    val stepAllowance = when {
                        !flying && isRamp -> MAX_RAMP_STEP_HEIGHT
                        canFlatStepUp -> MAX_FLAT_STEP_HEIGHT
                        else -> VERTICAL_OVERLAP_EPSILON
                    }
                    if (feetZ >= surface.highestWalkableTopZ - stepAllowance) {
                        val isFlatStepUp = canFlatStepUp &&
                            !isRamp &&
                            surface.highestWalkableTopZ > feetZ + VERTICAL_OVERLAP_EPSILON
                        val hasHeadroom = !isFlatStepUp ||
                            surface.highestWalkableTopZ + 2f * halfH <= computeCeilingHeight(x, y, state.z, prevHalfH, colliders)
                        if (hasHeadroom) {
                            continue
                        }
                    }
                }
                val mtv = c.horizontalMtv(
                    x,
                    y,
                    state.x,
                    state.y,
                    collisionZ,
                    effectiveHalfH,
                    travelVx = travelVx,
                    travelVy = travelVy,
                    accumPushX = accumPushX,
                    accumPushY = accumPushY,
                ) ?: continue
                x += mtv.x
                y += mtv.y
                accumPushX += mtv.x
                accumPushY += mtv.y
                val mtvLen = hypot(mtv.x, mtv.y)
                if (mtvLen > 1e-6f) {
                    val nx = mtv.x / mtvLen
                    val ny = mtv.y / mtvLen
                    val vn = vx * nx + vy * ny
                    if (vn < 0f) {
                        vx -= vn * nx
                        vy -= vn * ny
                    }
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

        // 7. Vertical integration, prim-top support, ceiling clamping, and terrain landing.
        val ceilingHeight = computeCeilingHeight(x, y, state.z, prevHalfH, colliders)
        val supportSurface = computeSupportSurface(
            x = x,
            y = y,
            currentZ = state.z,
            currentHalfH = prevHalfH,
            terrainHeight = terrainHeight,
            colliders = colliders,
            allowRampStepUp = !flying,
            allowFlatStepUp = canFlatStepUp,
            maxFlatStepCeilingZ = ceilingHeight,
            requiredHeight = 2f * halfH,
        )
        val supportHeight = supportSurface.height
        if (!flying && (state.crouching || crouching)) {
            val postureBaseZ = max(supportHeight, state.z - prevHalfH)
            val mustStayCrouchedAtTarget = postureBaseZ + 2f * STANDING_HALF_HEIGHT > ceilingHeight
            crouching = (grounded && wantCrouch) || mustStayCrouchedAtTarget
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
            val dropDistance = (state.z - prevHalfH) - (floorZ - halfH)
            val stepDownAllowance = if (supportSurface.normalZ < FLAT_NORMAL_Z_THRESHOLD) {
                MAX_RAMP_STEP_HEIGHT
            } else if (dropDistance > VERTICAL_OVERLAP_EPSILON) {
                val prevSupport = computeSupportSurface(
                    state.x,
                    state.y,
                    state.z,
                    prevHalfH,
                    terrainHeight,
                    colliders,
                    allowRampStepUp = false,
                )
                if (prevSupport.normalZ < FLAT_NORMAL_Z_THRESHOLD) {
                    MAX_RAMP_STEP_HEIGHT
                } else {
                    VERTICAL_OVERLAP_EPSILON
                }
            } else {
                VERTICAL_OVERLAP_EPSILON
            }
            if (dropDistance > stepDownAllowance) {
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

    private data class SupportSurface(
        val height: Float,
        val normalZ: Float,
    )

    private fun computeSupportSurface(
        x: Float,
        y: Float,
        currentZ: Float,
        currentHalfH: Float,
        terrainHeight: Float,
        colliders: List<PrimCollider>,
        allowRampStepUp: Boolean = true,
        allowFlatStepUp: Boolean = false,
        maxFlatStepCeilingZ: Float = MAX_ALTITUDE,
        requiredHeight: Float = 2f * STANDING_HALF_HEIGHT,
    ): SupportSurface {
        var support = terrainHeight
        var normalZ = 1f
        val feetZ = currentZ - currentHalfH
        for (i in colliders.indices) {
            val c = colliders[i]
            val surface = c.footprintSurfaceBounds(x, y) ?: continue
            if (!surface.hasWalkableTop) continue
            val isRamp = surface.walkableTopNormalZ < FLAT_NORMAL_Z_THRESHOLD
            val stepAllowance = when {
                allowRampStepUp && isRamp -> MAX_RAMP_STEP_HEIGHT
                allowFlatStepUp -> MAX_FLAT_STEP_HEIGHT
                else -> VERTICAL_OVERLAP_EPSILON
            }
            if (feetZ >= surface.highestWalkableTopZ - stepAllowance && surface.highestWalkableTopZ > support) {
                val isFlatStepUp = allowFlatStepUp &&
                    !isRamp &&
                    surface.highestWalkableTopZ > feetZ + VERTICAL_OVERLAP_EPSILON
                if (isFlatStepUp && surface.highestWalkableTopZ + requiredHeight > maxFlatStepCeilingZ) {
                    continue
                }
                support = surface.highestWalkableTopZ
                normalZ = surface.walkableTopNormalZ
            }
        }
        return SupportSurface(height = support, normalZ = normalZ)
    }

    /** Highest walkable floor surface (terrain or walkable top face of any prim currently under the avatar's feet). */
    fun computeSupportHeight(
        x: Float,
        y: Float,
        currentZ: Float,
        currentHalfH: Float,
        terrainHeight: Float,
        colliders: List<PrimCollider>,
        allowRampStepUp: Boolean = true,
    ): Float = computeSupportSurface(
        x = x,
        y = y,
        currentZ = currentZ,
        currentHalfH = currentHalfH,
        terrainHeight = terrainHeight,
        colliders = colliders,
        allowRampStepUp = allowRampStepUp,
    ).height

    /** Lowest overhead ceiling surface (bottom face of any prim currently above the avatar's head), or [MAX_ALTITUDE]. */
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
            val surface = c.footprintSurfaceBounds(x, y) ?: continue
            if (headZ <= surface.lowestBottomZ + VERTICAL_OVERLAP_EPSILON) {
                ceiling = min(ceiling, surface.lowestBottomZ)
            }
        }
        return ceiling
    }
}
