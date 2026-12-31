package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.AdjacentTerrainHeights
import app.linkpoint.viewer.world.TerrainChunkGrid
import app.linkpoint.viewer.world.TerrainLodPolicy

/**
 * Backend-agnostic GPU resource sink for [SharedTerrainChunkScheduler].
 *
 * Filament and OpenGL ES adapters implement the resource operations and optionally override the
 * zero-allocation lifecycle hooks ([beforeDrain], [beforeRebuildChunk], [onChunkRebuilt],
 * [onReset]) for backend-specific state such as Filament distance-gated shadow casting.
 */
internal interface SharedTerrainChunkSink<T : Any> {
    fun chunkVertexCount(chunk: T): Int

    fun chunkIndexCount(chunk: T): Int

    fun updateChunkVertices(chunkIdx: Int, chunk: T, face: MeshFace): Boolean

    fun uploadChunk(chunkIdx: Int, face: MeshFace): T?

    fun destroyChunk(chunkIdx: Int, chunk: T)

    fun uploadComposition(
        heights: FloatArray,
        size: Int,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        dirtyPatches: BooleanArray?,
        fullUpload: Boolean,
    ): Boolean

    fun beforeDrain(hasCamera: Boolean, camX: Float, camY: Float, camZ: Float) {}

    fun beforeRebuildChunk(chunkIdx: Int, hasCamera: Boolean, camX: Float, camY: Float, camZ: Float) {}

    fun onChunkRebuilt(chunkIdx: Int) {}

    fun onReset() {}
}

/**
 * Shared 64-chunk terrain scheduler for Filament and OpenGL ES renderers.
 *
 * Owns 8x8 chunk state arrays, transform and neighbor border invalidation, [TerrainLodPolicy]
 * stride hysteresis, initial-attach patch backfill, composition parameter tracking, scratch
 * [MeshFace] pooling, and camera-prioritized budgeted dirty-chunk draining.
 *
 * Backend lifecycle semantics are parameterized explicitly:
 * - [destroyBeforeUpload]: when `true` (Filament), destroys the previous chunk before calling
 *   [SharedTerrainChunkSink.uploadChunk]; when `false` (OpenGL ES), destroys the previous chunk
 *   only after upload succeeds.
 * - [continueOnUploadFailure]: when `true` (OpenGL ES), marks failed chunks in `attemptedThisFrame`
 *   and continues draining other dirty chunks; when `false` (Filament), stops draining on the first
 *   upload failure.
 * - [reuseScratchForUpload]: when `true` (OpenGL ES), passes the pooled scratch [MeshFace] to
 *   [SharedTerrainChunkSink.uploadChunk]; when `false` (Filament), allocates a fresh [MeshFace] via
 *   [TerrainChunkGrid.buildChunkMesh] for full uploads while pooling scratch for in-place updates.
 */
internal class SharedTerrainChunkScheduler<T : Any>(
    private val sink: SharedTerrainChunkSink<T>,
    private val throttle: TerrainRebuildThrottle = TerrainRebuildThrottle(),
    private val defaultStep: Int = TerrainLodPolicy.STEP_FULL,
    private val defaultMaxChunksPerFrame: Int = DEFAULT_MAX_CHUNKS_PER_FRAME,
    private val destroyBeforeUpload: Boolean,
    private val continueOnUploadFailure: Boolean,
    private val reuseScratchForUpload: Boolean,
) {
    @PublishedApi
    internal val chunkSlots: ArrayList<T?> =
        ArrayList<T?>(TerrainChunkGrid.CHUNK_COUNT).apply {
            repeat(TerrainChunkGrid.CHUNK_COUNT) { add(null) }
        }

    private val pendingDirtyChunks = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private val attemptedThisFrame = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private val appliedSteps = IntArray(TerrainChunkGrid.CHUNK_COUNT)
    private val chunkMinZ = FloatArray(TerrainChunkGrid.CHUNK_COUNT) { Float.NaN }
    private val chunkMaxZ = FloatArray(TerrainChunkGrid.CHUNK_COUNT) { Float.NaN }
    private var pendingDirtyCount = 0
    private var drainCursor = 0
    private var builtChunkCount = 0
    private var hasBuiltAnyChunk = false

    private var appliedBaseStep = TerrainLodPolicy.sanitizeStep(defaultStep)
    private var lastBaseStepChangeNanos = 0L
    private var latestHeights: FloatArray? = null

    private val chunkScratch = HashMap<Int, MeshFace>(4)
    private var hasUploadedComposition = false
    private var lastCompSize = 0
    private var lastCompHasInfo = false
    private var lastCompGridX = Int.MIN_VALUE
    private var lastCompGridY = Int.MIN_VALUE
    private val lastCompStartHeights = FloatArray(4)
    private val lastCompHeightRanges = FloatArray(4)
    private var lastOffsetX = 0f
    private var lastOffsetY = 0f
    private var lastScaleX = 1f
    private var lastScaleY = 1f
    private var lastNeighborsVersion = 0L
    private var lastNeighborsMask = 0

    val isReady: Boolean get() = builtChunkCount > 0
    val activeChunkCount: Int get() = builtChunkCount
    val pendingChunkCount: Int get() = pendingDirtyCount
    val hasBuiltChunks: Boolean get() = hasBuiltAnyChunk
    val currentStep: Int get() = appliedBaseStep

    fun chunkAt(idx: Int): T? = chunkSlots[idx]

    fun appliedStepForChunk(idx: Int): Int = appliedSteps[idx]

    fun chunkDistance(idx: Int, camX: Float, camY: Float, camZ: Float): Float {
        val bounds = TerrainChunkGrid.chunkBounds(idx % TerrainChunkGrid.CHUNKS_PER_EDGE, idx / TerrainChunkGrid.CHUNKS_PER_EDGE)
        return TerrainLodPolicy.chunkDistance(
            bounds = bounds, camX = camX, camY = camY, camZ = camZ,
            minZ = chunkMinZ[idx], maxZ = chunkMaxZ[idx],
            offsetX = lastOffsetX, offsetY = lastOffsetY, scaleX = lastScaleX, scaleY = lastScaleY,
        )
    }

    fun update(
        h: Heightmap,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        nowNanos: Long,
        step: Int = defaultStep,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        effectiveLodFactor: Float = Float.NaN,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        minStep: Int = defaultStep,
        maxChunksPerFrame: Int = defaultMaxChunksPerFrame,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ): Int {
        if (h.patchCount == 0) {
            if (hasBuiltAnyChunk || builtChunkCount > 0 || pendingDirtyCount > 0) reset(destroyChunks = true)
            return 0
        }

        if (offsetX != lastOffsetX || offsetY != lastOffsetY || scaleX != lastScaleX || scaleY != lastScaleY) {
            lastOffsetX = offsetX
            lastOffsetY = offsetY
            lastScaleX = scaleX
            lastScaleY = scaleY
            if (hasBuiltAnyChunk) markAllBuiltChunksDirty()
        }
        val neighborsVer = neighbors?.version ?: 0L
        val neighborsMask = computeNeighborsMask(neighbors)
        if (neighborsVer != lastNeighborsVersion || neighborsMask != lastNeighborsMask) {
            lastNeighborsVersion = neighborsVer
            lastNeighborsMask = neighborsMask
            if (hasBuiltAnyChunk) markBorderBuiltChunksDirty()
        }

        val budget = maxChunksPerFrame.coerceAtLeast(1)
        val hasCamera = camX.isFinite() && camY.isFinite()
        val useDistanceLod = hasCamera && effectiveLodFactor.isFinite()
        val requestedBaseStep = if (useDistanceLod) {
            TerrainLodPolicy.selectStep(effectiveLodFactor, budgetTier, minStep)
        } else {
            TerrainLodPolicy.sanitizeStep(step)
        }

        val strideChanged = hasBuiltAnyChunk && requestedBaseStep != appliedBaseStep
        val versionRebuild = throttle.shouldRebuild(h, nowNanos)
        val n = Heightmap.SIZE
        val compUploadNeeded = !hasUploadedComposition || compositionParamsChanged(n, info, gridX, gridY)
        val strideAllowed = strideChanged &&
            (versionRebuild || nowNanos - lastBaseStepChangeNanos >= TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS)
        if (!hasBuiltAnyChunk || strideAllowed) {
            appliedBaseStep = requestedBaseStep
            lastBaseStepChangeNanos = nowNanos
        }

        if (hasBuiltAnyChunk) {
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (chunkSlots[idx] == null) continue
                if (targetStepForChunk(idx, useDistanceLod, camX, camY, camZ) != appliedSteps[idx]) {
                    markChunkDirty(idx)
                }
            }
        }

        sink.beforeDrain(hasCamera, camX, camY, camZ)
        if (!versionRebuild && !strideAllowed && !compUploadNeeded && pendingDirtyCount == 0) return 0

        val heights: FloatArray = if (versionRebuild) {
            val (snapHeights, dirtyPatches) = h.snapshotHeightsAndConsumeDirty()
            latestHeights = snapHeights
            if (!hasBuiltAnyChunk) {
                val patchesPerEdge = Heightmap.PATCHES_PER_EDGE
                for (py in 0 until patchesPerEdge) {
                    for (px in 0 until patchesPerEdge) {
                        if (h.has(px, py)) dirtyPatches[py * patchesPerEdge + px] = true
                    }
                }
            }
            val dirtyChunks = TerrainChunkGrid.dirtyChunksForPatches(dirtyPatches)
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (dirtyChunks[idx]) markChunkDirty(idx)
            }
            if (strideAllowed && !useDistanceLod) markAllBuiltChunksDirty()
            if (sink.uploadComposition(snapHeights, n, info, gridX, gridY, dirtyPatches, compUploadNeeded)) {
                recordCompositionParams(n, info, gridX, gridY)
            }
            snapHeights
        } else {
            val snapHeights = if (strideAllowed || compUploadNeeded || latestHeights == null) {
                h.snapshotHeights().also { latestHeights = it }
            } else {
                latestHeights ?: h.snapshotHeights().also { latestHeights = it }
            }
            if (strideAllowed && !useDistanceLod) markAllBuiltChunksDirty()
            if (compUploadNeeded && sink.uploadComposition(snapHeights, n, info, gridX, gridY, null, true)) {
                recordCompositionParams(n, info, gridX, gridY)
            }
            snapHeights
        }

        if (pendingDirtyCount == 0) return 0
        if (continueOnUploadFailure) attemptedThisFrame.fill(false)

        var rebuiltCount = 0
        var attempts = 0
        while (rebuiltCount < budget && pendingDirtyCount > 0 && (!continueOnUploadFailure || attempts < TerrainChunkGrid.CHUNK_COUNT)) {
            val idx = pickNextDirtyChunk(hasCamera, camX, camY, camZ)
            if (idx < 0) break
            if (continueOnUploadFailure) {
                attemptedThisFrame[idx] = true
                attempts++
            }

            val cx = idx % TerrainChunkGrid.CHUNKS_PER_EDGE
            val cy = idx / TerrainChunkGrid.CHUNKS_PER_EDGE
            TerrainChunkGrid.computeChunkHeightRange(heights, cx, cy, chunkMinZ, chunkMaxZ, idx, neighbors = neighbors)
            val targetStep = targetStepForChunk(idx, useDistanceLod, camX, camY, camZ)
            sink.beforeRebuildChunk(idx, hasCamera, camX, camY, camZ)

            if (rebuildChunk(idx, cx, cy, heights, targetStep, neighbors)) {
                appliedSteps[idx] = targetStep
                pendingDirtyChunks[idx] = false
                pendingDirtyCount--
                rebuiltCount++
                hasBuiltAnyChunk = true
                sink.onChunkRebuilt(idx)
            } else if (!continueOnUploadFailure) {
                break
            }
        }
        return rebuiltCount
    }

    fun reset(destroyChunks: Boolean = true) {
        for (idx in 0 until chunkSlots.size) {
            val existing = chunkSlots[idx]
            if (existing != null) {
                if (destroyChunks) sink.destroyChunk(idx, existing)
                chunkSlots[idx] = null
            }
        }
        builtChunkCount = 0
        hasBuiltAnyChunk = false
        pendingDirtyChunks.fill(false)
        attemptedThisFrame.fill(false)
        appliedSteps.fill(0)
        chunkMinZ.fill(Float.NaN)
        chunkMaxZ.fill(Float.NaN)
        pendingDirtyCount = 0
        drainCursor = 0
        latestHeights = null
        appliedBaseStep = TerrainLodPolicy.sanitizeStep(defaultStep)
        lastBaseStepChangeNanos = 0L
        chunkScratch.clear()
        throttle.reset()
        hasUploadedComposition = false
        lastCompSize = 0
        lastCompHasInfo = false
        lastCompGridX = Int.MIN_VALUE
        lastCompGridY = Int.MIN_VALUE
        lastCompStartHeights.fill(0f)
        lastCompHeightRanges.fill(0f)
        lastOffsetX = 0f
        lastOffsetY = 0f
        lastScaleX = 1f
        lastScaleY = 1f
        lastNeighborsVersion = 0L
        lastNeighborsMask = 0
        sink.onReset()
    }

    private fun compositionParamsChanged(size: Int, info: TerrainInfo?, gridX: Int, gridY: Int): Boolean {
        if (lastCompSize != size || lastCompHasInfo != (info != null) || lastCompGridX != gridX || lastCompGridY != gridY) {
            return true
        }
        if (info != null) {
            for (i in 0..3) {
                if (lastCompStartHeights[i] != info.startHeights[i] || lastCompHeightRanges[i] != info.heightRanges[i]) {
                    return true
                }
            }
        }
        return false
    }

    private fun recordCompositionParams(size: Int, info: TerrainInfo?, gridX: Int, gridY: Int) {
        hasUploadedComposition = true
        lastCompSize = size
        lastCompHasInfo = info != null
        lastCompGridX = gridX
        lastCompGridY = gridY
        if (info != null) {
            for (i in 0..3) {
                lastCompStartHeights[i] = info.startHeights[i]
                lastCompHeightRanges[i] = info.heightRanges[i]
            }
        } else {
            lastCompStartHeights.fill(0f)
            lastCompHeightRanges.fill(0f)
        }
    }

    private fun markChunkDirty(idx: Int) {
        if (!pendingDirtyChunks[idx]) {
            pendingDirtyChunks[idx] = true
            pendingDirtyCount++
        }
    }

    private fun markAllBuiltChunksDirty() {
        for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
            if (chunkSlots[idx] != null) markChunkDirty(idx)
        }
    }

    private fun markBorderBuiltChunksDirty() {
        val lastEdge = TerrainChunkGrid.CHUNKS_PER_EDGE - 1
        for (cy in 0..lastEdge) {
            for (cx in 0..lastEdge) {
                if (cx == 0 || cx == lastEdge || cy == 0 || cy == lastEdge) {
                    val idx = cy * TerrainChunkGrid.CHUNKS_PER_EDGE + cx
                    if (chunkSlots[idx] != null) markChunkDirty(idx)
                }
            }
        }
    }

    private fun computeNeighborsMask(neighbors: AdjacentTerrainHeights?): Int {
        if (neighbors == null) return 0
        var mask = 0
        if (neighbors.east != null) mask = mask or 1
        if (neighbors.west != null) mask = mask or 2
        if (neighbors.north != null) mask = mask or 4
        if (neighbors.south != null) mask = mask or 8
        if (neighbors.northEast != null) mask = mask or 16
        if (neighbors.northWest != null) mask = mask or 32
        if (neighbors.southEast != null) mask = mask or 64
        if (neighbors.southWest != null) mask = mask or 128
        return mask
    }

    private fun targetStepForChunk(idx: Int, useDistanceLod: Boolean, camX: Float, camY: Float, camZ: Float): Int {
        if (!useDistanceLod) return appliedBaseStep
        return TerrainLodPolicy.selectChunkStepForBase(
            distance = chunkDistance(idx, camX, camY, camZ),
            baseStep = appliedBaseStep,
            previousStep = appliedSteps[idx].takeIf { it != 0 },
        )
    }

    private fun pickNextDirtyChunk(hasCamera: Boolean, camX: Float, camY: Float, camZ: Float): Int {
        if (hasCamera) {
            var bestIdx = -1
            var bestDist = Float.POSITIVE_INFINITY
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (!pendingDirtyChunks[idx] || (continueOnUploadFailure && attemptedThisFrame[idx])) continue
                val dist = chunkDistance(idx, camX, camY, camZ)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = idx
                }
            }
            return bestIdx
        }
        var scanned = 0
        while (scanned < TerrainChunkGrid.CHUNK_COUNT) {
            val idx = drainCursor
            drainCursor = (drainCursor + 1) % TerrainChunkGrid.CHUNK_COUNT
            scanned++
            if (pendingDirtyChunks[idx] && (!continueOnUploadFailure || !attemptedThisFrame[idx])) return idx
        }
        return -1
    }

    private fun rebuildChunk(
        idx: Int,
        cx: Int,
        cy: Int,
        heights: FloatArray,
        step: Int,
        neighbors: AdjacentTerrainHeights?,
    ): Boolean {
        val bounds = TerrainChunkGrid.chunkBounds(cx, cy, stitchEast = neighbors?.hasEast == true, stitchNorth = neighbors?.hasNorth == true)
        val w = TerrainChunkGrid.chunkSampleWidth(bounds, step)
        val hSamples = TerrainChunkGrid.chunkSampleHeight(bounds, step)
        val vertCount = TerrainChunkGrid.chunkVertexCount(w, hSamples, includeSkirts = true)
        val indexCount = TerrainChunkGrid.chunkIndexCount(w, hSamples, includeSkirts = true)
        val existing = chunkSlots[idx]
        val canUpdateInPlace = existing != null &&
            sink.chunkVertexCount(existing) == vertCount &&
            sink.chunkIndexCount(existing) == indexCount

        var filledScratch: MeshFace? = null
        if (reuseScratchForUpload || canUpdateInPlace) {
            val scratch = chunkScratch.getOrPut((w shl 16) or hSamples) {
                MeshFace(0, FloatArray(vertCount * 3), FloatArray(vertCount * 3), FloatArray(vertCount * 2), TerrainChunkGrid.buildChunkIndices(w, hSamples, includeSkirts = true))
            }
            TerrainChunkGrid.fillChunkVertices(
                heights = heights, cx = cx, cy = cy, pos = scratch.positions, nrm = scratch.normals, uv = scratch.uvs,
                step = step, includeSkirts = true, offsetX = lastOffsetX, offsetY = lastOffsetY, scaleX = lastScaleX, scaleY = lastScaleY, neighbors = neighbors,
            )
            filledScratch = scratch
            if (canUpdateInPlace && sink.updateChunkVertices(idx, existing, scratch)) return true
        }

        if (destroyBeforeUpload && existing != null) {
            sink.destroyChunk(idx, existing)
            chunkSlots[idx] = null
            builtChunkCount--
        }

        val uploadFace = if (reuseScratchForUpload) {
            checkNotNull(filledScratch)
        } else {
            TerrainChunkGrid.buildChunkMesh(
                heights = heights, cx = cx, cy = cy, step = step, includeSkirts = true,
                offsetX = lastOffsetX, offsetY = lastOffsetY, scaleX = lastScaleX, scaleY = lastScaleY, neighbors = neighbors,
            )
        }
        val built = sink.uploadChunk(idx, uploadFace) ?: return false
        if (!destroyBeforeUpload && existing != null) {
            sink.destroyChunk(idx, existing)
        } else {
            builtChunkCount++
        }
        chunkSlots[idx] = built
        return true
    }

    companion object {
        const val DEFAULT_MAX_CHUNKS_PER_FRAME = 8
        const val BALANCED_MAX_CHUNKS_PER_FRAME = 4
        const val CONSTRAINED_MAX_CHUNKS_PER_FRAME = 2

        /**
         * Pure-Kotlin policy resolving the per-frame terrain chunk rebuild budget from hardware
         * [deviceTier], adaptive governor [budgetTier], and [batterySaverEnabled].
         */
        fun resolveMaxChunksPerFrame(
            deviceTier: DeviceTier,
            budgetTier: AdaptiveFrameGovernor.BudgetTier,
            batterySaverEnabled: Boolean,
        ): Int = when {
            deviceTier == DeviceTier.CONSTRAINED ||
                batterySaverEnabled ||
                budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> CONSTRAINED_MAX_CHUNKS_PER_FRAME

            budgetTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> BALANCED_MAX_CHUNKS_PER_FRAME

            else -> DEFAULT_MAX_CHUNKS_PER_FRAME
        }
    }
}
