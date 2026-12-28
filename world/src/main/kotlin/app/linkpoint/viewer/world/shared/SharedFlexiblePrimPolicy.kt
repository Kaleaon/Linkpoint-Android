package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.ThermalPressure
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Render-thread-owned reusable scratch arrays for allocation-free flexible prim deformation,
 * nearest-first per-frame candidate selection, and dynamic vertex packing.
 *
 * Each renderer instance (`WorldRenderer` / `GlesWorldRenderer`) must own its own instance and
 * never share it across threads.
 */
internal class FlexiScratchBuffers {
    var positions: FloatArray = FloatArray(0)
        private set
    var normals: FloatArray = FloatArray(0)
        private set
    var tangents: FloatArray = FloatArray(0)
        private set
    var bitangents: FloatArray = FloatArray(0)
        private set
    val boundsMinMax: FloatArray = FloatArray(6)

    var candidateIds: LongArray = LongArray(0)
        private set
    var candidateDistSq: FloatArray = FloatArray(0)
        private set
    var candidatePriority: BooleanArray = BooleanArray(0)
        private set
    var candidateCount: Int = 0
        internal set

    fun ensureCapacity(vertexCount: Int) {
        val needed = vertexCount * 3
        if (positions.size < needed) {
            positions = FloatArray(needed)
            normals = FloatArray(needed)
            tangents = FloatArray(needed)
            bitangents = FloatArray(needed)
        }
    }

    fun ensureCandidateCapacity(capacity: Int) {
        if (capacity <= 0) return
        if (candidateIds.size < capacity) {
            candidateIds = LongArray(capacity)
            candidateDistSq = FloatArray(capacity)
            candidatePriority = BooleanArray(capacity)
        }
    }

    fun resetCandidates() {
        candidateCount = 0
    }
}

/**
 * Shared pure-Kotlin distance culling, frustum gating, bend-radius padding, governor-scaled
 * cadence staggering, and nearest-first per-frame cap selection policy for CPU flexible prim
 * deformation across both Filament ([app.linkpoint.viewer.world.WorldRenderer]) and OpenGL ES
 * ([app.linkpoint.viewer.world.gles.GlesWorldRenderer]).
 */
object SharedFlexiblePrimPolicy {
    /** Match Filament `WorldRenderer.AVATAR_SKIN_DISTANCE` and GLES `AVATAR_SKIN_DISTANCE`. */
    const val MAX_FLEXI_DISTANCE_METERS = 48f
    const val MAX_FLEXI_DISTANCE_SQ = MAX_FLEXI_DISTANCE_METERS * MAX_FLEXI_DISTANCE_METERS

    /** Sentinel value meaning no per-frame active flexible prim count cap is applied. */
    const val UNRESTRICTED_MAX_UPDATES_PER_FRAME = Int.MAX_VALUE

    /** Sentinel returned by [evaluateUpdateDistanceSq] when a prim is culled or off-cadence. */
    const val INELIGIBLE_DISTANCE_SQ = -1f

    /** 8 m near-camera frustum guard matching [SharedSceneCuller.NEAR_GUARD_DIST_SQ]. */
    const val NEAR_CAMERA_GUARD_DIST_SQ = SharedSceneCuller.NEAR_GUARD_DIST_SQ
    const val MIN_FRUSTUM_RADIUS = 0.5f

    const val FULL_STEP_DIVISOR = 1
    const val BALANCED_STEP_DIVISOR = 2
    const val CONSERVE_STEP_DIVISOR = 3
    const val BATTERY_SAVER_STEP_DIVISOR = 4
    const val CONSTRAINED_FULL_STEP_DIVISOR = 2
    const val CONSTRAINED_BALANCED_STEP_DIVISOR = 3
    const val CONSTRAINED_CONSERVE_STEP_DIVISOR = 4

    /**
     * Resolve the flexible prim update cadence divisor from [tier], [deviceTier],
     * [batterySaverEnabled], and [thermalPressure].
     *
     * For `STANDARD` and `HIGH_END`:
     * - `FULL`: every frame (`1`)
     * - `BALANCED`: every 2nd frame (`2`)
     * - `CONSERVE` or `THROTTLING`: every 3rd frame (`3`)
     * - `batterySaverEnabled`: every 4th frame (`4`)
     *
     * For `CONSTRAINED`:
     * - `FULL`: every 2nd frame (`2`)
     * - `BALANCED`: every 3rd frame (`3`)
     * - `CONSERVE`, `THROTTLING`, or `batterySaverEnabled`: every 4th frame (`4`)
     */
    fun resolveStepDivisor(
        tier: AdaptiveFrameGovernor.BudgetTier,
        batterySaverEnabled: Boolean = false,
        thermalPressure: ThermalPressure = ThermalPressure.NONE,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Int {
        val isConstrained = deviceTier == DeviceTier.CONSTRAINED
        val tierDivisor = if (isConstrained) {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> CONSTRAINED_FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> CONSTRAINED_BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSTRAINED_CONSERVE_STEP_DIVISOR
            }
        } else {
            when (tier) {
                AdaptiveFrameGovernor.BudgetTier.FULL -> FULL_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.BALANCED -> BALANCED_STEP_DIVISOR
                AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSERVE_STEP_DIVISOR
            }
        }
        return when {
            batterySaverEnabled -> maxOf(tierDivisor, BATTERY_SAVER_STEP_DIVISOR)

            thermalPressure == ThermalPressure.THROTTLING -> maxOf(
                tierDivisor,
                if (isConstrained) CONSTRAINED_CONSERVE_STEP_DIVISOR else CONSERVE_STEP_DIVISOR,
            )

            else -> tierDivisor
        }
    }

    /**
     * Resolve the world-space wind direction for flexible prims from an evaluated [WeatherFrame].
     *
     * Falls back to [FlexibleParams.DEFAULT_WIND_DIR] when weather wind drift is inactive or zero
     * so clear-weather frames allocate nothing.
     */
    fun resolveWorldWindDir(weatherFrame: WeatherFrame?): Vec3 {
        if (weatherFrame == null) return FlexibleParams.DEFAULT_WIND_DIR
        val dx = weatherFrame.windDriftX
        val dy = weatherFrame.windDriftY
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6f || !lenSq.isFinite()) return FlexibleParams.DEFAULT_WIND_DIR
        val invLen = 1f / sqrt(lenSq)
        return Vec3(dx * invLen, dy * invLen, 0f)
    }

    /**
     * Compute a conservative, rotation-invariant world-space bounding sphere radius covering the
     * prim's rest extents plus maximum possible [FlexibleParams] spine bend under any prim
     * orientation (including when world gravity rotates onto local X or Y axes).
     */
    fun expandedBoundingRadius(
        worldHalfExtents: Vec3,
        scale: Vec3,
        flex: FlexibleParams,
    ): Float {
        val baseRadius = worldHalfExtents.length()
        val flexScale = ((flex.softness.coerceIn(0, 3) + 1) * 0.08f) / flex.tension.coerceAtLeast(0.25f)
        val absWind = abs(flex.wind)
        val maxWorldForceX = abs(flex.force.x)
        val maxWorldForceY = abs(flex.force.y)
        val maxWorldForceZ = abs(flex.gravity) * 0.45f + abs(flex.force.z)
        val staticForceMag = sqrt(
            maxWorldForceX * maxWorldForceX +
                maxWorldForceY * maxWorldForceY +
                maxWorldForceZ * maxWorldForceZ,
        )
        val maxLocalBend = (absWind + staticForceMag) * flexScale
        val maxScale = maxOf(abs(scale.x), abs(scale.y), abs(scale.z)).coerceAtLeast(0.01f)
        return (baseRadius + maxLocalBend * maxScale).coerceAtLeast(MIN_FRUSTUM_RADIUS)
    }

    /**
     * Deterministic per-object slot staggering so staggered flexible prim updates spread evenly
     * across [stepDivisor] consecutive frames without per-object state maps.
     */
    fun shouldStepOnFrame(
        localId: Long,
        frameIndex: Long,
        stepDivisor: Int,
    ): Boolean {
        val divisor = stepDivisor.coerceAtLeast(1)
        if (divisor == 1) return true
        val slot = Math.floorMod(localId, divisor.toLong())
        val phase = Math.floorMod(frameIndex, divisor.toLong())
        return slot == phase
    }

    /**
     * Evaluate whether the flexible prim identified by [localId] at [worldCenterPos] is eligible
     * to deform and upload vertices on [frameIndex], returning its squared camera distance (`>= 0f`)
     * when eligible or [INELIGIBLE_DISTANCE_SQ] (`-1f`) when culled or off-cadence.
     *
     * 1. Rejects prims beyond [maxDistanceMeters] (48 m default) or with non-finite coordinates.
     * 2. Rejects prims outside [frustumCuller] using [expandedBoundingRadius], except within the
     *    8 m near-camera guard ([NEAR_CAMERA_GUARD_DIST_SQ]).
     * 3. Applies deterministic staggered cadence via [shouldStepOnFrame].
     */
    fun evaluateUpdateDistanceSq(
        localId: Long,
        worldCenterPos: Vec3,
        worldHalfExtents: Vec3,
        scale: Vec3,
        flex: FlexibleParams,
        camX: Float,
        camY: Float,
        camZ: Float,
        frustumCuller: FrustumCuller?,
        frameIndex: Long,
        stepDivisor: Int,
        maxDistanceMeters: Float = MAX_FLEXI_DISTANCE_METERS,
    ): Float {
        val dx = worldCenterPos.x - camX
        val dy = worldCenterPos.y - camY
        val dz = worldCenterPos.z - camZ
        val distSq = dx * dx + dy * dy + dz * dz
        val maxDistSq = maxDistanceMeters * maxDistanceMeters
        if (!distSq.isFinite() || distSq > maxDistSq) return INELIGIBLE_DISTANCE_SQ
        if (frustumCuller != null && distSq > NEAR_CAMERA_GUARD_DIST_SQ) {
            val radius = expandedBoundingRadius(worldHalfExtents, scale, flex)
            if (!frustumCuller.intersectsSphere(worldCenterPos, radius)) return INELIGIBLE_DISTANCE_SQ
        }
        return if (shouldStepOnFrame(localId, frameIndex, stepDivisor)) distSq else INELIGIBLE_DISTANCE_SQ
    }

    /**
     * Evaluate whether the flexible prim identified by [localId] at [worldCenterPos] should deform
     * and upload vertices on [frameIndex].
     *
     * 1. Rejects prims beyond [maxDistanceMeters] (48 m default).
     * 2. Rejects prims outside [frustumCuller] using [expandedBoundingRadius], except within the
     *    8 m near-camera guard ([NEAR_CAMERA_GUARD_DIST_SQ]).
     * 3. Applies deterministic staggered cadence via [shouldStepOnFrame].
     */
    fun shouldUpdateFlexiPrim(
        localId: Long,
        worldCenterPos: Vec3,
        worldHalfExtents: Vec3,
        scale: Vec3,
        flex: FlexibleParams,
        camX: Float,
        camY: Float,
        camZ: Float,
        frustumCuller: FrustumCuller?,
        frameIndex: Long,
        stepDivisor: Int,
        maxDistanceMeters: Float = MAX_FLEXI_DISTANCE_METERS,
    ): Boolean = evaluateUpdateDistanceSq(
        localId = localId,
        worldCenterPos = worldCenterPos,
        worldHalfExtents = worldHalfExtents,
        scale = scale,
        flex = flex,
        camX = camX,
        camY = camY,
        camZ = camZ,
        frustumCuller = frustumCuller,
        frameIndex = frameIndex,
        stepDivisor = stepDivisor,
        maxDistanceMeters = maxDistanceMeters,
    ) >= 0f

    /**
     * Reset and size [scratch] candidate arrays for an allocation-free nearest-first selection
     * pass bounded to [maxUpdates] prims.
     */
    internal fun beginNearestSelection(
        scratch: FlexiScratchBuffers,
        maxUpdates: Int,
    ) {
        scratch.resetCandidates()
        if (maxUpdates > 0 && maxUpdates < UNRESTRICTED_MAX_UPDATES_PER_FRAME) {
            scratch.ensureCandidateCapacity(maxUpdates)
        }
    }

    /**
     * Offer an eligible flexible prim to the bounded top-[maxUpdates] selector stored in
     * [scratch].
     *
     * Uses an in-place binary max-heap where index `0` is the worst kept candidate (non-priority
     * before priority, farthest squared distance first, largest [localId] on exact distance ties),
     * giving `O(N log K)` selection with zero per-frame object allocations.
     */
    internal fun offerNearestCandidate(
        scratch: FlexiScratchBuffers,
        maxUpdates: Int,
        localId: Long,
        distSq: Float,
        priority: Boolean = false,
    ) {
        if (maxUpdates <= 0 || !distSq.isFinite()) return
        val ids = scratch.candidateIds
        val dists = scratch.candidateDistSq
        val prios = scratch.candidatePriority
        val count = scratch.candidateCount
        if (count < maxUpdates) {
            var idx = count
            scratch.candidateCount = count + 1
            while (idx > 0) {
                val parent = (idx - 1) ushr 1
                if (isWorseCandidate(priority, distSq, localId, prios[parent], dists[parent], ids[parent])) {
                    ids[idx] = ids[parent]
                    dists[idx] = dists[parent]
                    prios[idx] = prios[parent]
                    idx = parent
                } else {
                    break
                }
            }
            ids[idx] = localId
            dists[idx] = distSq
            prios[idx] = priority
        } else if (count > 0 && isWorseCandidate(prios[0], dists[0], ids[0], priority, distSq, localId)) {
            siftDownWorstHeap(ids, dists, prios, count, 0, localId, distSq, priority)
        }
    }

    /**
     * Finalize the bounded selection in [scratch] by sorting the kept candidates in-place into
     * priority-first, nearest-first order (`candidateIds[0 until count]`), returning the number
     * of selected candidates.
     */
    internal fun finishNearestSelection(scratch: FlexiScratchBuffers): Int {
        val count = scratch.candidateCount
        if (count <= 1) return count
        val ids = scratch.candidateIds
        val dists = scratch.candidateDistSq
        val prios = scratch.candidatePriority
        for (end in count - 1 downTo 1) {
            val movedId = ids[end]
            val movedDist = dists[end]
            val movedPrio = prios[end]
            ids[end] = ids[0]
            dists[end] = dists[0]
            prios[end] = prios[0]
            siftDownWorstHeap(ids, dists, prios, end, 0, movedId, movedDist, movedPrio)
        }
        return count
    }

    private fun isWorseCandidate(
        prioA: Boolean,
        distSqA: Float,
        idA: Long,
        prioB: Boolean,
        distSqB: Float,
        idB: Long,
    ): Boolean {
        if (prioA != prioB) return !prioA
        if (distSqA != distSqB) return distSqA > distSqB
        return idA > idB
    }

    private fun siftDownWorstHeap(
        ids: LongArray,
        dists: FloatArray,
        prios: BooleanArray,
        heapSize: Int,
        startIdx: Int,
        keyId: Long,
        keyDistSq: Float,
        keyPriority: Boolean,
    ) {
        var idx = startIdx
        val half = heapSize ushr 1
        while (idx < half) {
            var worstChild = (idx shl 1) + 1
            val rightChild = worstChild + 1
            if (rightChild < heapSize &&
                isWorseCandidate(
                    prios[rightChild],
                    dists[rightChild],
                    ids[rightChild],
                    prios[worstChild],
                    dists[worstChild],
                    ids[worstChild],
                )
            ) {
                worstChild = rightChild
            }
            if (!isWorseCandidate(
                    prios[worstChild],
                    dists[worstChild],
                    ids[worstChild],
                    keyPriority,
                    keyDistSq,
                    keyId,
                )
            ) {
                break
            }
            ids[idx] = ids[worstChild]
            dists[idx] = dists[worstChild]
            prios[idx] = prios[worstChild]
            idx = worstChild
        }
        ids[idx] = keyId
        dists[idx] = keyDistSq
        prios[idx] = keyPriority
    }
}
