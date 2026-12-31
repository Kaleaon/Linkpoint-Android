package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedTerrainChunkScheduler
import app.linkpoint.viewer.world.shared.SharedTerrainChunkSink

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
    throttle: TerrainRebuildThrottle = TerrainRebuildThrottle(),
    private val defaultMaxChunksPerFrame: Int = DEFAULT_MAX_CHUNKS_PER_FRAME,
    private val shadowRadiusMeters: Float = TerrainLodPolicy.DEFAULT_SHADOW_CAST_DISTANCE_METERS,
) {
    private val chunkCastShadows = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private val chunkShadowInitialized = BooleanArray(TerrainChunkGrid.CHUNK_COUNT)
    private var activeShadowRadiusMeters = shadowRadiusMeters
    private var frameShadowDirty = false
    private var pendingDesiredCast = false

    private val scheduler: SharedTerrainChunkScheduler<T> = SharedTerrainChunkScheduler(
        sink = object : SharedTerrainChunkSink<T> {
            override fun chunkVertexCount(chunk: T): Int = sink.chunkVertexCount(chunk)

            override fun chunkIndexCount(chunk: T): Int = sink.chunkIndexCount(chunk)

            override fun updateChunkVertices(chunkIdx: Int, chunk: T, face: MeshFace): Boolean {
                if (!sink.updateChunkVertices(chunkIdx, chunk, face)) return false
                if (!chunkShadowInitialized[chunkIdx] || chunkCastShadows[chunkIdx] != pendingDesiredCast) {
                    sink.setChunkCastShadows(chunkIdx, chunk, pendingDesiredCast)
                }
                return true
            }

            override fun uploadChunk(chunkIdx: Int, face: MeshFace): T? = sink.uploadChunk(chunkIdx, face, pendingDesiredCast)

            override fun destroyChunk(chunkIdx: Int, chunk: T) = sink.destroyChunk(chunkIdx, chunk)

            override fun uploadComposition(
                heights: FloatArray,
                size: Int,
                info: TerrainInfo?,
                gridX: Int,
                gridY: Int,
                dirtyPatches: BooleanArray?,
                fullUpload: Boolean,
            ): Boolean {
                sink.uploadComposition(heights, info, gridX, gridY)
                return true
            }

            override fun beforeDrain(hasCamera: Boolean, camX: Float, camY: Float, camZ: Float) {
                if (!scheduler.hasBuiltChunks) return
                val allowNoCam = activeShadowRadiusMeters.isFinite() && activeShadowRadiusMeters > 0f
                for (idx in 0 until TerrainChunkGrid.CHUNK_COUNT) {
                    val existing = scheduler.chunkAt(idx) ?: continue
                    val desiredCast = desiredCastForChunk(idx, hasCamera, camX, camY, camZ, allowNoCam)
                    if (!chunkShadowInitialized[idx] || desiredCast != chunkCastShadows[idx]) {
                        sink.setChunkCastShadows(idx, existing, desiredCast)
                        chunkCastShadows[idx] = desiredCast
                        chunkShadowInitialized[idx] = true
                        frameShadowDirty = true
                    }
                }
            }

            override fun beforeRebuildChunk(chunkIdx: Int, hasCamera: Boolean, camX: Float, camY: Float, camZ: Float) {
                val allowNoCam = activeShadowRadiusMeters.isFinite() && activeShadowRadiusMeters > 0f
                pendingDesiredCast = desiredCastForChunk(chunkIdx, hasCamera, camX, camY, camZ, allowNoCam)
            }

            override fun onChunkRebuilt(chunkIdx: Int) {
                val prevInitialized = chunkShadowInitialized[chunkIdx]
                val prevCast = chunkCastShadows[chunkIdx]
                chunkCastShadows[chunkIdx] = pendingDesiredCast
                chunkShadowInitialized[chunkIdx] = true
                if (pendingDesiredCast || (prevInitialized && prevCast != pendingDesiredCast)) {
                    frameShadowDirty = true
                }
            }

            override fun onReset() {
                chunkCastShadows.fill(false)
                chunkShadowInitialized.fill(false)
            }
        },
        throttle = throttle,
        defaultStep = TerrainLodPolicy.STEP_FULL,
        defaultMaxChunksPerFrame = defaultMaxChunksPerFrame,
        destroyBeforeUpload = true,
        continueOnUploadFailure = false,
        reuseScratchForUpload = false,
    )

    val pendingChunkCount: Int get() = scheduler.pendingChunkCount
    val hasBuiltChunks: Boolean get() = scheduler.hasBuiltChunks

    fun appliedStepForChunk(idx: Int): Int = scheduler.appliedStepForChunk(idx)

    fun castsShadowsForChunk(idx: Int): Boolean = chunkCastShadows[idx]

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
        activeShadowRadiusMeters = shadowRadiusMeters
        frameShadowDirty = false
        val hadBuiltBefore = scheduler.hasBuiltChunks
        val rebuiltCount = scheduler.update(
            h, info, gridX, gridY, nowNanos, step, camX, camY, camZ, effectiveLodFactor,
            budgetTier, minStep, maxChunksPerFrame, offsetX, offsetY, scaleX, scaleY, neighbors,
        )
        if (h.patchCount == 0 && hadBuiltBefore && !scheduler.hasBuiltChunks) {
            frameShadowDirty = true
        }
        return TerrainUpdateResult(rebuiltChunks = rebuiltCount, shadowDirty = frameShadowDirty)
    }

    fun reset() = scheduler.reset(destroyChunks = true)

    private fun desiredCastForChunk(
        idx: Int,
        hasCamera: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        shadowsAllowedWithoutCamera: Boolean,
    ): Boolean = if (hasCamera) {
        TerrainLodPolicy.shouldCastShadows(
            distance = scheduler.chunkDistance(idx, camX, camY, camZ),
            previouslyCasting = if (chunkShadowInitialized[idx]) chunkCastShadows[idx] else null,
            shadowRadiusMeters = activeShadowRadiusMeters,
        )
    } else {
        shadowsAllowedWithoutCamera
    }

    companion object {
        const val DEFAULT_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.DEFAULT_MAX_CHUNKS_PER_FRAME
        const val BALANCED_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.BALANCED_MAX_CHUNKS_PER_FRAME
        const val CONSTRAINED_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.CONSTRAINED_MAX_CHUNKS_PER_FRAME

        /**
         * Pure-Kotlin policy resolving the per-frame Filament terrain chunk rebuild budget from
         * hardware [deviceTier], adaptive governor [budgetTier], and [batterySaverEnabled].
         */
        fun resolveMaxChunksPerFrame(
            deviceTier: DeviceTier,
            budgetTier: AdaptiveFrameGovernor.BudgetTier,
            batterySaverEnabled: Boolean,
        ): Int = SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(deviceTier, budgetTier, batterySaverEnabled)
    }
}
