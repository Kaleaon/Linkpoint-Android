package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor

/**
 * GPU resource sink for [FilamentTerrainChunkController], allowing pure-Kotlin JVM unit tests to
 * verify per-chunk LOD rings, camera-prioritized budgeted draining, and distance-gated shadow
 * toggling without requiring a live Filament native engine.
 */
internal interface FilamentTerrainChunkSink<T : Any> {
    fun chunkVertexCount(chunk: T): Int

    fun chunkIndexCount(chunk: T): Int

    fun updateChunkVertices(
        chunkIdx: Int,
        chunk: T,
        face: MeshFace,
    ): Boolean

    fun uploadChunk(
        chunkIdx: Int,
        face: MeshFace,
        castShadows: Boolean,
    ): T?

    fun setChunkCastShadows(
        chunkIdx: Int,
        chunk: T,
        castShadows: Boolean,
    )

    fun destroyChunk(
        chunkIdx: Int,
        chunk: T,
    )

    fun uploadComposition(
        heights: FloatArray,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
    )
}

/**
 * Pure-Kotlin per-chunk LOD, budgeted rebuild, and distance-gated shadow controller for Filament
 * [TerrainRenderer].
 */
internal class FilamentTerrainChunkController<T : Any>(
    private val sink: FilamentTerrainChunkSink<T>,
    private val throttle: TerrainRebuildThrottle = TerrainRebuildThrottle(),
    private val defaultMaxChunksPerFrame: Int = DEFAULT_MAX_CHUNKS_PER_FRAME,
    private val shadowRadiusMeters: Float = TerrainLodPolicy.DEFAULT_SHADOW_CAST_DISTANCE_METERS,
) {
    private val chunks = arrayOfNulls<Any>(TerrainChunkGrid.CHUNK_COUNT)
    private val appliedSteps = IntArray(TerrainChunkGrid.CHUNK_COUNT)
    private val chunkCastShadows = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private val chunkShadowInitialized = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private val chunkMinZ = FloatArray(TerrainChunkGrid.CHUNK_COUNT) { Float.NaN }
    private val chunkMaxZ = FloatArray(TerrainChunkGrid.CHUNK_COUNT) { Float.NaN }
    private val pendingDirtyChunks = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private var pendingDirtyCount = 0
    private var drainCursor = 0
    private var hasBuiltAnyChunk = false
    private var appliedBaseStep = TerrainLodPolicy.STEP_FULL
    private var lastBaseStepChangeNanos = 0L
    private var latestHeights: FloatArray? = null
    private val chunkUpdateScratch = HashMap<Int, MeshFace>(4)
    private var hasUploadedComposition = false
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

    val pendingChunkCount: Int get() = pendingDirtyCount
    val hasBuiltChunks: Boolean get() = hasBuiltAnyChunk

    fun appliedStepForChunk(idx: Int): Int = appliedSteps[idx]

    fun castsShadowsForChunk(idx: Int): Boolean = chunkCastShadows[idx]

    @Suppress("UNCHECKED_CAST")
    private fun chunkAt(idx: Int): T? = chunks[idx] as T?

    fun update(
        h: Heightmap,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        nowNanos: Long,
        step: Int = TerrainLodPolicy.STEP_FULL,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        effectiveLodFactor: Float = Float.NaN,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        minStep: Int = TerrainLodPolicy.STEP_FULL,
        maxChunksPerFrame: Int = defaultMaxChunksPerFrame,
        shadowRadiusMeters: Float = this.shadowRadiusMeters,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ): TerrainUpdateResult {
        if (h.patchCount == 0) {
            if (hasBuiltAnyChunk || pendingDirtyCount > 0) {
                val hadBuiltChunks = hasBuiltAnyChunk
                reset()
                return TerrainUpdateResult(rebuiltChunks = 0, shadowDirty = hadBuiltChunks)
            }
            return TerrainUpdateResult(rebuiltChunks = 0, shadowDirty = false)
        }

        val transformChanged = offsetX != lastOffsetX || offsetY != lastOffsetY ||
            scaleX != lastScaleX || scaleY != lastScaleY
        if (transformChanged) {
            lastOffsetX = offsetX
            lastOffsetY = offsetY
            lastScaleX = scaleX
            lastScaleY = scaleY
            if (hasBuiltAnyChunk) {
                for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                    if (appliedSteps[idx] != 0) markChunkDirty(idx)
                }
            }
        }
        val neighborsVer = neighbors?.version ?: 0L
        val neighborsMask = neighborsMask(neighbors)
        if (neighborsVer != lastNeighborsVersion || neighborsMask != lastNeighborsMask) {
            lastNeighborsVersion = neighborsVer
            lastNeighborsMask = neighborsMask
            if (hasBuiltAnyChunk) {
                markBorderChunksDirty()
            }
        }

        val budget = maxChunksPerFrame.coerceAtLeast(1)
        val hasCamera = camX.isFinite() && camY.isFinite()
        val useDistanceLod = hasCamera && effectiveLodFactor.isFinite()
        val requestedBaseStep = if (useDistanceLod) {
            TerrainLodPolicy.selectStep(effectiveLodFactor, budgetTier, minStep)
        } else {
            TerrainLodPolicy.sanitizeStep(step)
        }

        val versionRebuild = throttle.shouldRebuild(h, nowNanos)
        val compUploadNeeded = !hasUploadedComposition || compositionParamsChanged(info, gridX, gridY)
        val baseStepChanged = hasBuiltAnyChunk && requestedBaseStep != appliedBaseStep
        val baseStepAllowed = !hasBuiltAnyChunk ||
            (
                baseStepChanged &&
                    (
                        versionRebuild ||
                            nowNanos - lastBaseStepChangeNanos >= TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS
                        )
                )
        if (baseStepAllowed) {
            appliedBaseStep = requestedBaseStep
            lastBaseStepChangeNanos = nowNanos
        }

        // Mark built chunks dirty if their target per-chunk stride changed.
        if (hasBuiltAnyChunk) {
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                val applied = appliedSteps[idx]
                if (applied == 0) continue
                val target = targetStepForChunk(idx, useDistanceLod, camX, camY, camZ)
                if (target != applied) {
                    markChunkDirty(idx)
                }
            }
        }

        // Toggle shadow casting on built chunks purely via RenderableManager without rebuilding buffers.
        var shadowDirty = false
        val shadowsAllowedWithoutCamera = shadowRadiusMeters.isFinite() && shadowRadiusMeters > 0f
        if (hasBuiltAnyChunk) {
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                val existing = chunkAt(idx) ?: continue
                val desiredCast = if (hasCamera) {
                    val dist = chunkDistance(idx, camX, camY, camZ)
                    val prevCast = if (chunkShadowInitialized[idx]) chunkCastShadows[idx] else null
                    TerrainLodPolicy.shouldCastShadows(
                        distance = dist,
                        previouslyCasting = prevCast,
                        shadowRadiusMeters = shadowRadiusMeters,
                    )
                } else {
                    shadowsAllowedWithoutCamera
                }
                if (!chunkShadowInitialized[idx] || desiredCast != chunkCastShadows[idx]) {
                    sink.setChunkCastShadows(idx, existing, desiredCast)
                    chunkCastShadows[idx] = desiredCast
                    chunkShadowInitialized[idx] = true
                    shadowDirty = true
                }
            }
        }

        if (!versionRebuild && !compUploadNeeded && pendingDirtyCount == 0) {
            return TerrainUpdateResult(rebuiltChunks = 0, shadowDirty = shadowDirty)
        }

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
            sink.uploadComposition(snapHeights, info, gridX, gridY)
            recordCompositionParams(info, gridX, gridY)
            val dirtyChunks = TerrainChunkGrid.dirtyChunksForPatches(dirtyPatches)
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (dirtyChunks[idx]) {
                    markChunkDirty(idx)
                }
            }
            snapHeights
        } else {
            val snapHeights = latestHeights ?: h.snapshotHeights().also { latestHeights = it }
            if (compUploadNeeded) {
                sink.uploadComposition(snapHeights, info, gridX, gridY)
                recordCompositionParams(info, gridX, gridY)
            }
            snapHeights
        }

        if (pendingDirtyCount == 0) {
            return TerrainUpdateResult(rebuiltChunks = 0, shadowDirty = shadowDirty)
        }

        var rebuiltCount = 0
        while (rebuiltCount < budget && pendingDirtyCount > 0) {
            val idx = pickNextDirtyChunk(hasCamera, camX, camY, camZ)
            if (idx < 0) break

            val cx = idx % TerrainChunkGrid.CHUNKS_PER_EDGE
            val cy = idx / TerrainChunkGrid.CHUNKS_PER_EDGE
            TerrainChunkGrid.computeChunkHeightRange(heights, cx, cy, chunkMinZ, chunkMaxZ, idx, neighbors = neighbors)
            val targetStep = targetStepForChunk(idx, useDistanceLod, camX, camY, camZ)
            val desiredCast = if (hasCamera) {
                val dist = chunkDistance(idx, camX, camY, camZ)
                val prevCast = if (chunkShadowInitialized[idx]) chunkCastShadows[idx] else null
                TerrainLodPolicy.shouldCastShadows(
                    distance = dist,
                    previouslyCasting = prevCast,
                    shadowRadiusMeters = shadowRadiusMeters,
                )
            } else {
                shadowsAllowedWithoutCamera
            }

            if (rebuildChunk(idx, cx, cy, heights, targetStep, desiredCast, neighbors)) {
                val prevInitialized = chunkShadowInitialized[idx]
                val prevCast = chunkCastShadows[idx]
                appliedSteps[idx] = targetStep
                chunkCastShadows[idx] = desiredCast
                chunkShadowInitialized[idx] = true
                pendingDirtyChunks[idx] = false
                pendingDirtyCount--
                rebuiltCount++
                hasBuiltAnyChunk = true
                if (desiredCast || (prevInitialized && prevCast != desiredCast)) {
                    shadowDirty = true
                }
            } else {
                break
            }
        }

        return TerrainUpdateResult(rebuiltChunks = rebuiltCount, shadowDirty = shadowDirty)
    }

    fun reset() {
        for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
            val existing = chunkAt(idx)
            if (existing != null) {
                sink.destroyChunk(idx, existing)
                chunks[idx] = null
            }
        }
        appliedSteps.fill(0)
        chunkCastShadows.fill(false)
        chunkShadowInitialized.fill(false)
        chunkMinZ.fill(Float.NaN)
        chunkMaxZ.fill(Float.NaN)
        pendingDirtyChunks.fill(false)
        pendingDirtyCount = 0
        drainCursor = 0
        hasBuiltAnyChunk = false
        appliedBaseStep = TerrainLodPolicy.STEP_FULL
        lastBaseStepChangeNanos = 0L
        latestHeights = null
        chunkUpdateScratch.clear()
        hasUploadedComposition = false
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
        throttle.reset()
    }

    private fun compositionParamsChanged(
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
    ): Boolean {
        val hasInfo = info != null
        if (lastCompHasInfo != hasInfo) return true
        if (lastCompGridX != gridX || lastCompGridY != gridY) return true
        if (info != null) {
            for (i in 0..3) {
                if (lastCompStartHeights[i] != info.startHeights[i] ||
                    lastCompHeightRanges[i] != info.heightRanges[i]
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun recordCompositionParams(
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
    ) {
        hasUploadedComposition = true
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

    private fun markBorderChunksDirty() {
        val lastEdge = TerrainChunkGrid.CHUNKS_PER_EDGE - 1
        for (cy in 0..lastEdge) {
            for (cx in 0..lastEdge) {
                if (cx == 0 || cx == lastEdge || cy == 0 || cy == lastEdge) {
                    val idx = cy * TerrainChunkGrid.CHUNKS_PER_EDGE + cx
                    if (appliedSteps[idx] != 0) markChunkDirty(idx)
                }
            }
        }
    }

    private fun neighborsMask(neighbors: AdjacentTerrainHeights?): Int {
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

    private fun chunkDistance(idx: Int, camX: Float, camY: Float, camZ: Float): Float {
        val cx = idx % TerrainChunkGrid.CHUNKS_PER_EDGE
        val cy = idx / TerrainChunkGrid.CHUNKS_PER_EDGE
        val bounds = TerrainChunkGrid.chunkBounds(cx, cy)
        return TerrainLodPolicy.chunkDistance(
            bounds = bounds,
            camX = camX,
            camY = camY,
            camZ = camZ,
            minZ = chunkMinZ[idx],
            maxZ = chunkMaxZ[idx],
            offsetX = lastOffsetX,
            offsetY = lastOffsetY,
            scaleX = lastScaleX,
            scaleY = lastScaleY,
        )
    }

    private fun targetStepForChunk(
        idx: Int,
        useDistanceLod: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
    ): Int {
        if (!useDistanceLod) return appliedBaseStep
        val dist = chunkDistance(idx, camX, camY, camZ)
        val prev = appliedSteps[idx].takeIf { it != 0 }
        return TerrainLodPolicy.selectChunkStepForBase(
            distance = dist,
            baseStep = appliedBaseStep,
            previousStep = prev,
        )
    }

    private fun pickNextDirtyChunk(hasCamera: Boolean, camX: Float, camY: Float, camZ: Float): Int {
        if (hasCamera) {
            var bestIdx = -1
            var bestDist = Float.POSITIVE_INFINITY
            for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                if (!pendingDirtyChunks[idx]) continue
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
            if (pendingDirtyChunks[idx]) return idx
        }
        return -1
    }

    private fun rebuildChunk(
        idx: Int,
        cx: Int,
        cy: Int,
        heights: FloatArray,
        step: Int,
        castShadows: Boolean,
        neighbors: AdjacentTerrainHeights?,
    ): Boolean {
        val bounds = TerrainChunkGrid.chunkBounds(
            cx = cx,
            cy = cy,
            stitchEast = neighbors?.hasEast == true,
            stitchNorth = neighbors?.hasNorth == true,
        )
        val w = TerrainChunkGrid.chunkSampleWidth(bounds, step)
        val hSamples = TerrainChunkGrid.chunkSampleHeight(bounds, step)
        val vertCount = TerrainChunkGrid.chunkVertexCount(w, hSamples, includeSkirts = true)
        val indexCount = TerrainChunkGrid.chunkIndexCount(w, hSamples, includeSkirts = true)
        val existing = chunkAt(idx)
        if (existing != null &&
            sink.chunkVertexCount(existing) == vertCount &&
            sink.chunkIndexCount(existing) == indexCount
        ) {
            val shapeKey = (w shl 16) or hSamples
            val scratch = chunkUpdateScratch.getOrPut(shapeKey) {
                MeshFace(
                    0,
                    FloatArray(vertCount * 3),
                    FloatArray(vertCount * 3),
                    FloatArray(vertCount * 2),
                    TerrainChunkGrid.buildChunkIndices(w, hSamples, includeSkirts = true),
                )
            }
            TerrainChunkGrid.fillChunkVertices(
                heights = heights,
                cx = cx,
                cy = cy,
                pos = scratch.positions,
                nrm = scratch.normals,
                uv = scratch.uvs,
                step = step,
                includeSkirts = true,
                offsetX = lastOffsetX,
                offsetY = lastOffsetY,
                scaleX = lastScaleX,
                scaleY = lastScaleY,
                neighbors = neighbors,
            )
            if (sink.updateChunkVertices(idx, existing, scratch)) {
                if (!chunkShadowInitialized[idx] || chunkCastShadows[idx] != castShadows) {
                    sink.setChunkCastShadows(idx, existing, castShadows)
                }
                return true
            }
        }

        if (existing != null) {
            sink.destroyChunk(idx, existing)
            chunks[idx] = null
        }
        val meshFace = TerrainChunkGrid.buildChunkMesh(
            heights = heights,
            cx = cx,
            cy = cy,
            step = step,
            includeSkirts = true,
            offsetX = lastOffsetX,
            offsetY = lastOffsetY,
            scaleX = lastScaleX,
            scaleY = lastScaleY,
            neighbors = neighbors,
        )
        val built = sink.uploadChunk(idx, meshFace, castShadows) ?: return false
        chunks[idx] = built
        return true
    }

    companion object {
        const val DEFAULT_MAX_CHUNKS_PER_FRAME = 8
        const val BALANCED_MAX_CHUNKS_PER_FRAME = 4
        const val CONSTRAINED_MAX_CHUNKS_PER_FRAME = 2

        /**
         * Pure-Kotlin policy resolving the per-frame Filament terrain chunk rebuild budget from
         * hardware [deviceTier], adaptive governor [budgetTier], and [batterySaverEnabled].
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
