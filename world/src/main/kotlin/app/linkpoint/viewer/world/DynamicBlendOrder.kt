package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy

/**
 * Pure-Kotlin dynamic per-primitive `blendOrder` solver for multi-face transparent Filament
 * renderables (both all-blend primary entities and mixed-object companion `blendEntity`
 * renderables).
 *
 * Ranks blended primitives from farthest (`blendOrder = 0`) to nearest
 * (`blendOrder = N - 1`) using the same camera-relative world centroid distance formula as
 * `computeGlesDrawItemDistSq`, with zero per-frame allocations, camera/transform movement
 * thresholding, and rank-swap hysteresis to prevent flickering near equidistant angles.
 *
 * `globalBlendOrderEnabled` is intentionally kept disabled (`false`) so Filament continues
 * to sort distinct transparent entities against each other by entity depth.
 */
object DynamicBlendOrder {
    /** Filament's 15-bit local blendOrder ceiling (`0..32767`). */
    const val MAX_BLEND_ORDER: Int = 0x7FFF

    /** Default squared camera translation threshold (0.01 m -> 1e-4 m^2) below which re-sorting is skipped. */
    const val DEFAULT_CAMERA_MOVE_EPSILON_SQ: Float = 1e-4f

    /** Default squared normalized camera forward delta below which orientation is treated as unchanged. */
    const val DEFAULT_CAMERA_ORIENTATION_EPSILON_SQ: Float = 1e-4f

    /** Minimum squared-distance advantage required before swapping two previously ordered faces. */
    const val DEFAULT_HYSTERESIS_ABS_DIST_SQ: Float = 1e-4f

    /** Relative squared-distance hysteresis ratio (`0.1%` of max distSq) to suppress depth-tie jitter. */
    const val DEFAULT_HYSTERESIS_REL_DIST_SQ: Float = 1e-3f

    /** Reusable per-delegate scratch buffers for zero-allocation hot-loop sorting. */
    class ScratchBuffers(initialCapacity: Int = 16) {
        var distSq: FloatArray = FloatArray(initialCapacity.coerceAtLeast(2))
            private set
        var sortedPrimIndices: IntArray = IntArray(initialCapacity.coerceAtLeast(2))
            private set
        var computedRanks: IntArray = IntArray(initialCapacity.coerceAtLeast(2))
            private set
        var rankSeen: BooleanArray = BooleanArray(initialCapacity.coerceAtLeast(2))
            private set

        fun ensureCapacity(count: Int) {
            if (count <= distSq.size) return
            var next = distSq.size.coerceAtLeast(8)
            while (next < count) next *= 2
            distSq = FloatArray(next)
            sortedPrimIndices = IntArray(next)
            computedRanks = IntArray(next)
            rankSeen = BooleanArray(next)
        }
    }

    /**
     * Per-object dirty-tracking state for dynamic blend-order updates. Lazily allocated only
     * for world objects that hold two or more blended faces on a single entity.
     */
    class ObjectSortState {
        var hasSortedOnce: Boolean = false
            private set
        var lastCamX: Float = Float.NaN
            private set
        var lastCamY: Float = Float.NaN
            private set
        var lastCamZ: Float = Float.NaN
            private set
        var lastCamFwdX: Float = Float.NaN
            private set
        var lastCamFwdY: Float = Float.NaN
            private set
        var lastCamFwdZ: Float = Float.NaN
            private set
        var lastTransformRevision: Int = Int.MIN_VALUE
            private set

        fun invalidate() {
            hasSortedOnce = false
            lastTransformRevision = Int.MIN_VALUE
        }

        fun needsResort(
            camX: Float,
            camY: Float,
            camZ: Float,
            camFwdX: Float,
            camFwdY: Float,
            camFwdZ: Float,
            transformRevision: Int,
            cameraMoveEpsilonSq: Float = DEFAULT_CAMERA_MOVE_EPSILON_SQ,
            cameraOrientationEpsilonSq: Float = DEFAULT_CAMERA_ORIENTATION_EPSILON_SQ,
        ): Boolean {
            if (!hasSortedOnce || transformRevision != lastTransformRevision) return true
            val dcx = camX - lastCamX
            val dcy = camY - lastCamY
            val dcz = camZ - lastCamZ
            if (dcx * dcx + dcy * dcy + dcz * dcz > cameraMoveEpsilonSq) return true
            val dfx = camFwdX - lastCamFwdX
            val dfy = camFwdY - lastCamFwdY
            val dfz = camFwdZ - lastCamFwdZ
            return dfx * dfx + dfy * dfy + dfz * dfz > cameraOrientationEpsilonSq
        }

        fun recordSorted(
            camX: Float,
            camY: Float,
            camZ: Float,
            camFwdX: Float,
            camFwdY: Float,
            camFwdZ: Float,
            transformRevision: Int,
        ) {
            hasSortedOnce = true
            lastCamX = camX
            lastCamY = camY
            lastCamZ = camZ
            lastCamFwdX = camFwdX
            lastCamFwdY = camFwdY
            lastCamFwdZ = camFwdZ
            lastTransformRevision = transformRevision
        }
    }

    /**
     * Resolves which entity on a `Drawn` object requires dynamic per-face `blendOrder`
     * sorting, or `0` when the object is a HUD object, all-opaque, or has fewer than two
     * blended faces on any single entity.
     */
    fun resolveTargetEntity(
        primaryEntity: Int,
        blendEntity: Int,
        primaryFaceIndices: IntArray,
        blendFaceIndices: IntArray,
        plan: WorldRenderOptimization.SplitRenderablePlan,
        hud: Boolean,
    ): Int {
        if (hud) return 0
        return if (plan.isMixed) {
            if (blendEntity != 0 && blendFaceIndices.size >= 2) blendEntity else 0
        } else {
            if (primaryEntity != 0 &&
                plan.primaryPriority == FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES &&
                primaryFaceIndices.size >= 2
            ) {
                primaryEntity
            } else {
                0
            }
        }
    }

    /**
     * Resolves the face-index array corresponding to [resolveTargetEntity] without allocating
     * a new array.
     */
    fun resolveTargetFaceIndices(
        primaryFaceIndices: IntArray,
        blendFaceIndices: IntArray,
        plan: WorldRenderOptimization.SplitRenderablePlan,
        hud: Boolean,
    ): IntArray {
        if (hud) return EMPTY_INT_ARRAY
        return if (plan.isMixed) {
            if (blendFaceIndices.size >= 2) blendFaceIndices else EMPTY_INT_ARRAY
        } else {
            if (plan.primaryPriority == FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES &&
                primaryFaceIndices.size >= 2
            ) {
                primaryFaceIndices
            } else {
                EMPTY_INT_ARRAY
            }
        }
    }

    /**
     * Computes squared distance from camera `([camX], [camY], [camZ])` to a face's local sort
     * center transformed by column-major 4x4 [modelMatrix], matching `computeGlesDrawItemDistSq`.
     */
    fun computeFaceCentroidDistSq(
        modelMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        localCenterX: Float,
        localCenterY: Float,
        localCenterZ: Float,
    ): Float {
        if (modelMatrix.size < 16) return 0f
        val lx: Float
        val ly: Float
        val lz: Float
        if (localCenterX.isFinite() && localCenterY.isFinite() && localCenterZ.isFinite()) {
            lx = localCenterX
            ly = localCenterY
            lz = localCenterZ
        } else {
            lx = 0f
            ly = 0f
            lz = 0f
        }
        val wx: Float
        val wy: Float
        val wz: Float
        if (lx == 0f && ly == 0f && lz == 0f) {
            wx = modelMatrix[12]
            wy = modelMatrix[13]
            wz = modelMatrix[14]
        } else {
            val tx = modelMatrix[0] * lx + modelMatrix[4] * ly + modelMatrix[8] * lz + modelMatrix[12]
            val ty = modelMatrix[1] * lx + modelMatrix[5] * ly + modelMatrix[9] * lz + modelMatrix[13]
            val tz = modelMatrix[2] * lx + modelMatrix[6] * ly + modelMatrix[10] * lz + modelMatrix[14]
            if (tx.isFinite() && ty.isFinite() && tz.isFinite()) {
                wx = tx
                wy = ty
                wz = tz
            } else {
                wx = modelMatrix[12]
                wy = modelMatrix[13]
                wz = modelMatrix[14]
            }
        }
        val dx = wx - camX
        val dy = wy - camY
        val dz = wz - camZ
        return dx * dx + dy * dy + dz * dz
    }

    /**
     * Computes initial back-to-front `blendOrder` ranks (`0` = farthest .. `N - 1` = nearest)
     * into [outRanks] for `RenderableManager.Builder.blendOrder` setup.
     */
    fun computeInitialBlendOrders(
        faceIndices: IntArray,
        faceLocalSortCenters: FloatArray,
        modelMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        scratch: ScratchBuffers,
        outRanks: IntArray,
    ) {
        val count = faceIndices.size
        if (count <= 0) return
        if (count == 1) {
            outRanks[0] = 0
            return
        }
        scratch.ensureCapacity(count)
        computeDistancesInto(
            faceIndices = faceIndices,
            faceLocalSortCenters = faceLocalSortCenters,
            modelMatrix = modelMatrix,
            camX = camX,
            camY = camY,
            camZ = camZ,
            outDistSq = scratch.distSq,
        )
        val sorted = scratch.sortedPrimIndices
        for (p in 0 until count) {
            sorted[p] = p
        }
        sortBackToFrontInPlace(
            sortedPrimIndices = sorted,
            distSq = scratch.distSq,
            count = count,
            useHysteresis = false,
            hysteresisAbsDistSq = 0f,
            hysteresisRelDistSq = 0f,
        )
        for (rank in 0 until count) {
            outRanks[sorted[rank]] = rank.coerceAtMost(MAX_BLEND_ORDER)
        }
    }

    /**
     * Updates per-primitive `blendOrder` ranks in place when the camera or object transform
     * moved beyond threshold, invoking [onRankChanged] only for primitives whose rank changed.
     *
     * Returns the number of primitives whose `blendOrder` was updated (`0` when skipped or
     * when all computed ranks match [appliedRanks]).
     */
    inline fun updateBlendOrders(
        faceIndices: IntArray,
        faceLocalSortCenters: FloatArray,
        modelMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        camFwdX: Float,
        camFwdY: Float,
        camFwdZ: Float,
        transformRevision: Int,
        state: ObjectSortState,
        appliedRanks: IntArray,
        scratch: ScratchBuffers,
        cameraMoveEpsilonSq: Float = DEFAULT_CAMERA_MOVE_EPSILON_SQ,
        cameraOrientationEpsilonSq: Float = DEFAULT_CAMERA_ORIENTATION_EPSILON_SQ,
        hysteresisAbsDistSq: Float = DEFAULT_HYSTERESIS_ABS_DIST_SQ,
        hysteresisRelDistSq: Float = DEFAULT_HYSTERESIS_REL_DIST_SQ,
        onRankChanged: (primIdx: Int, newBlendOrder: Int) -> Unit,
    ): Int {
        val count = faceIndices.size
        if (count < 2 || appliedRanks.size < count) return 0
        if (!state.needsResort(
                camX = camX,
                camY = camY,
                camZ = camZ,
                camFwdX = camFwdX,
                camFwdY = camFwdY,
                camFwdZ = camFwdZ,
                transformRevision = transformRevision,
                cameraMoveEpsilonSq = cameraMoveEpsilonSq,
                cameraOrientationEpsilonSq = cameraOrientationEpsilonSq,
            )
        ) {
            return 0
        }
        val hadPreviousSort = state.hasSortedOnce
        scratch.ensureCapacity(count)
        computeDistancesInto(
            faceIndices = faceIndices,
            faceLocalSortCenters = faceLocalSortCenters,
            modelMatrix = modelMatrix,
            camX = camX,
            camY = camY,
            camZ = camZ,
            outDistSq = scratch.distSq,
        )
        val sorted = scratch.sortedPrimIndices
        val hasValidPreviousOrder = hadPreviousSort &&
            initializeSortedOrderFromPreviousRanks(appliedRanks, count, sorted, scratch.rankSeen)
        if (!hasValidPreviousOrder) {
            for (p in 0 until count) {
                sorted[p] = p
            }
        }
        sortBackToFrontInPlace(
            sortedPrimIndices = sorted,
            distSq = scratch.distSq,
            count = count,
            useHysteresis = hasValidPreviousOrder,
            hysteresisAbsDistSq = hysteresisAbsDistSq,
            hysteresisRelDistSq = hysteresisRelDistSq,
        )
        val computedRanks = scratch.computedRanks
        for (rank in 0 until count) {
            computedRanks[sorted[rank]] = rank.coerceAtMost(MAX_BLEND_ORDER)
        }
        var updated = 0
        for (p in 0 until count) {
            val nextRank = computedRanks[p]
            if (appliedRanks[p] != nextRank) {
                appliedRanks[p] = nextRank
                onRankChanged(p, nextRank)
                updated++
            }
        }
        state.recordSorted(
            camX = camX,
            camY = camY,
            camZ = camZ,
            camFwdX = camFwdX,
            camFwdY = camFwdY,
            camFwdZ = camFwdZ,
            transformRevision = transformRevision,
        )
        return updated
    }

    @PublishedApi
    internal fun computeDistancesInto(
        faceIndices: IntArray,
        faceLocalSortCenters: FloatArray,
        modelMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        outDistSq: FloatArray,
    ) {
        for (p in faceIndices.indices) {
            val faceIdx = faceIndices[p]
            val base = faceIdx * 3
            val lx: Float
            val ly: Float
            val lz: Float
            if (base >= 0 && base + 2 < faceLocalSortCenters.size) {
                lx = faceLocalSortCenters[base]
                ly = faceLocalSortCenters[base + 1]
                lz = faceLocalSortCenters[base + 2]
            } else {
                lx = 0f
                ly = 0f
                lz = 0f
            }
            outDistSq[p] = computeFaceCentroidDistSq(
                modelMatrix = modelMatrix,
                camX = camX,
                camY = camY,
                camZ = camZ,
                localCenterX = lx,
                localCenterY = ly,
                localCenterZ = lz,
            )
        }
    }

    @PublishedApi
    internal fun initializeSortedOrderFromPreviousRanks(
        appliedRanks: IntArray,
        count: Int,
        outSortedPrimIndices: IntArray,
        rankSeen: BooleanArray,
    ): Boolean {
        for (i in 0 until count) {
            rankSeen[i] = false
        }
        for (p in 0 until count) {
            val r = appliedRanks[p]
            if (r < 0 || r >= count || rankSeen[r]) {
                return false
            }
            rankSeen[r] = true
            outSortedPrimIndices[r] = p
        }
        return true
    }

    @PublishedApi
    internal fun sortBackToFrontInPlace(
        sortedPrimIndices: IntArray,
        distSq: FloatArray,
        count: Int,
        useHysteresis: Boolean,
        hysteresisAbsDistSq: Float,
        hysteresisRelDistSq: Float,
    ) {
        for (i in 1 until count) {
            val keyPrim = sortedPrimIndices[i]
            val keyDist = distSq[keyPrim]
            var j = i - 1
            while (j >= 0) {
                val leftPrim = sortedPrimIndices[j]
                val leftDist = distSq[leftPrim]
                val shouldMoveBefore = if (useHysteresis) {
                    val margin = maxOf(hysteresisAbsDistSq, maxOf(keyDist, leftDist) * hysteresisRelDistSq)
                    keyDist > leftDist + margin
                } else {
                    keyDist > leftDist
                }
                if (!shouldMoveBefore) break
                sortedPrimIndices[j + 1] = leftPrim
                j--
            }
            sortedPrimIndices[j + 1] = keyPrim
        }
    }

    private val EMPTY_INT_ARRAY: IntArray = IntArray(0)
}
