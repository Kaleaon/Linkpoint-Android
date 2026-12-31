package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.AdjacentTerrainHeights
import app.linkpoint.viewer.world.TerrainLodPolicy
import app.linkpoint.viewer.world.resolveTerrainEmissiveFactor
import app.linkpoint.viewer.world.resolveTerrainTextureId
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedTerrainChunkScheduler
import app.linkpoint.viewer.world.shared.SharedTerrainChunkSink
import java.util.UUID

/**
 * GPU resource sink for [GlesTerrainChunkUpdater], allowing pure-Kotlin unit tests to exercise
 * dirty-chunk isolation, per-frame chunk budgeting, composition sub-rect uploads, and lifecycle
 * teardown without requiring a live EGL context.
 */
internal interface GlesTerrainChunkSink<T : Any> {
    fun chunkVertexCount(chunk: T): Int

    fun chunkIndexCount(chunk: T): Int

    fun updateChunkVertices(
        chunk: T,
        face: MeshFace,
    ): Boolean

    fun uploadChunk(face: MeshFace): T?

    fun destroyChunk(chunk: T)

    fun uploadComposition(
        size: Int,
        bytes: ByteArray,
        rect: TerrainComposition.DirtyRect,
        fullUpload: Boolean,
    ): Boolean
}

/**
 * Pure-Kotlin 8x8 dirty-chunk terrain controller for [GlesEnvironmentPasses].
 *
 * Partitions the 256x256 region heightmap into 64 reusable chunks via [SharedTerrainChunkScheduler],
 * consumes dirty patch masks from [Heightmap.snapshotHeightsAndConsumeDirty], uploads only the
 * dirty bounding sub-rectangle of the composition texture when region parameters are unchanged,
 * and drains pending dirty chunks within a bounded per-frame chunk rebuild budget.
 */
internal class GlesTerrainChunkUpdater<T : Any>(
    internal val sink: GlesTerrainChunkSink<T>,
    throttle: TerrainRebuildThrottle = TerrainRebuildThrottle(),
    private val defaultStep: Int = TerrainLodPolicy.STEP_FULL,
    private val defaultMaxChunksPerFrame: Int = DEFAULT_MAX_CHUNKS_PER_FRAME,
) {
    private var compValues: FloatArray? = null
    private var compBytes: ByteArray? = null

    private val scheduler: SharedTerrainChunkScheduler<T> = SharedTerrainChunkScheduler(
        sink = object : SharedTerrainChunkSink<T> {
            override fun chunkVertexCount(chunk: T): Int = sink.chunkVertexCount(chunk)

            override fun chunkIndexCount(chunk: T): Int = sink.chunkIndexCount(chunk)

            override fun updateChunkVertices(chunkIdx: Int, chunk: T, face: MeshFace): Boolean = sink.updateChunkVertices(chunk, face)

            override fun uploadChunk(chunkIdx: Int, face: MeshFace): T? = sink.uploadChunk(face)

            override fun destroyChunk(chunkIdx: Int, chunk: T) = sink.destroyChunk(chunk)

            override fun uploadComposition(
                heights: FloatArray,
                size: Int,
                info: TerrainInfo?,
                gridX: Int,
                gridY: Int,
                dirtyPatches: BooleanArray?,
                fullUpload: Boolean,
            ): Boolean = updateCompositionTexture(heights, size, info, gridX, gridY, dirtyPatches, fullUpload)
        },
        throttle = throttle,
        defaultStep = defaultStep,
        defaultMaxChunksPerFrame = defaultMaxChunksPerFrame,
        destroyBeforeUpload = false,
        continueOnUploadFailure = true,
        reuseScratchForUpload = true,
    )

    @PublishedApi
    internal val chunkSlots: ArrayList<T?> get() = scheduler.chunkSlots

    val isReady: Boolean get() = scheduler.isReady
    val activeChunkCount: Int get() = scheduler.activeChunkCount
    val pendingChunkCount: Int get() = scheduler.pendingChunkCount
    val currentStep: Int get() = scheduler.currentStep

    fun appliedStepForChunk(idx: Int): Int = scheduler.appliedStepForChunk(idx)

    /**
     * Advance dirty terrain chunk rebuilds and composition texture uploads.
     *
     * @return the number of terrain chunks uploaded to the GPU during this call (`0` when no
     *   geometry changed). Callers must invalidate their shadow cache whenever this is `> 0` or
     *   whenever [isReady] transitions from `true` to `false` after a zero-patch clear.
     */
    fun update(
        h: Heightmap,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        nowNanos: Long,
        step: Int = defaultStep,
        maxChunksPerFrame: Int = defaultMaxChunksPerFrame,
        camX: Float = Float.NaN,
        camY: Float = Float.NaN,
        camZ: Float = Float.NaN,
        effectiveLodFactor: Float = Float.NaN,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        minStep: Int = defaultStep,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        scaleX: Float = 1f,
        scaleY: Float = 1f,
        neighbors: AdjacentTerrainHeights? = null,
    ): Int = scheduler.update(
        h, info, gridX, gridY, nowNanos, step, camX, camY, camZ, effectiveLodFactor,
        budgetTier, minStep, maxChunksPerFrame, offsetX, offsetY, scaleX, scaleY, neighbors,
    )

    inline fun forEachChunk(action: (T) -> Unit) {
        val slots = chunkSlots
        for (i in 0 until slots.size) {
            val chunk = slots[i]
            if (chunk != null) action(chunk)
        }
    }

    /** Drop all chunk handles and reset state after `EGL_CONTEXT_LOST` without issuing GL deletes. */
    fun handleContextLost() = scheduler.reset(destroyChunks = false)

    /** Destroy all active GPU chunk buffers and release scratch arrays. */
    fun destroy() {
        scheduler.reset(destroyChunks = true)
        compValues = null
        compBytes = null
    }

    private fun updateCompositionTexture(
        heights: FloatArray,
        size: Int,
        info: TerrainInfo?,
        gridX: Int,
        gridY: Int,
        dirtyPatches: BooleanArray?,
        fullUpload: Boolean,
    ): Boolean {
        val sampleCount = size * size
        val valuesScratch =
            compValues?.takeIf { it.size == sampleCount }
                ?: FloatArray(sampleCount).also { compValues = it }
        val bytesScratch =
            compBytes?.takeIf { it.size == sampleCount }
                ?: ByteArray(sampleCount).also { compBytes = it }

        val effectiveFullUpload = fullUpload || dirtyPatches == null
        val rect =
            if (effectiveFullUpload) {
                TerrainComposition.DirtyRect(0, 0, size, size)
            } else {
                TerrainComposition.dirtyRectForPatches(dirtyPatches) ?: return false
            }

        val values =
            if (info != null) {
                TerrainComposition.composeSubRect(
                    heights = heights,
                    size = size,
                    p =
                    TerrainComposition.Params(
                        info.startHeights,
                        info.heightRanges,
                        gridX * 256.0,
                        gridY * 256.0,
                    ),
                    rect = rect,
                    out = valuesScratch,
                )
            } else {
                val yEnd = rect.y + rect.height
                val xEnd = rect.x + rect.width
                for (j in rect.y until yEnd) {
                    val rowOffset = j * size
                    for (i in rect.x until xEnd) {
                        valuesScratch[rowOffset + i] = 1.5f
                    }
                }
                valuesScratch
            }

        val bytes = TerrainComposition.toSubRectBytes(values, size, rect, bytesScratch)
        return sink.uploadComposition(
            size = size,
            bytes = bytes,
            rect = rect,
            fullUpload = effectiveFullUpload,
        )
    }

    companion object {
        const val DEFAULT_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.DEFAULT_MAX_CHUNKS_PER_FRAME
        const val BALANCED_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.BALANCED_MAX_CHUNKS_PER_FRAME
        const val CONSTRAINED_MAX_CHUNKS_PER_FRAME = SharedTerrainChunkScheduler.CONSTRAINED_MAX_CHUNKS_PER_FRAME

        /**
         * Pure-Kotlin policy resolving the per-frame terrain chunk rebuild budget from hardware
         * [deviceTier], OpenGL ES capability ([isEs3]), adaptive governor [budgetTier], and
         * [batterySaverEnabled].
         */
        fun resolveMaxChunksPerFrame(
            deviceTier: DeviceTier,
            isEs3: Boolean,
            budgetTier: AdaptiveFrameGovernor.BudgetTier,
            batterySaverEnabled: Boolean,
        ): Int = if (!isEs3) {
            CONSTRAINED_MAX_CHUNKS_PER_FRAME
        } else {
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = deviceTier,
                budgetTier = budgetTier,
                batterySaverEnabled = batterySaverEnabled,
            )
        }
    }
}

internal fun resolveGlesTerrainDetailTextureIds(
    info: TerrainInfo,
    out: MutableList<UUID>,
    resolveMaterialBaseColor: ((UUID) -> UUID?)? = null,
) {
    for (i in 0..3) {
        val matId = info.materialIds.getOrNull(i)?.takeIf { it != FaceAppearance.NULL_ID }
        val pbrBaseId = if (matId != null && resolveMaterialBaseColor != null) {
            resolveMaterialBaseColor(matId)?.takeIf { it != FaceAppearance.NULL_ID }
        } else {
            null
        }
        out[i] = pbrBaseId ?: info.detailTextureIds.getOrNull(i) ?: FaceAppearance.NULL_ID
    }
}

internal fun resolveGlesEs2TerrainLayers(
    info: TerrainInfo,
    pbrEnabled: Boolean,
    requestMaterial: ((UUID) -> Unit)?,
    peekMaterial: ((UUID) -> GltfMaterial?)?,
    resolveMaterialBaseColor: ((UUID) -> UUID?)?,
    outDetailIds: MutableList<UUID>,
    outFallbacks: Array<FloatArray>,
    outBaseColorFactors: Array<FloatArray>,
    outEmissiveFactors: Array<FloatArray>,
    rlvaCameraTextureOverride: app.linkpoint.core.tools.RlvaCameraTextureOverride? = null,
) {
    for (i in 0..3) {
        val matId = if (pbrEnabled) {
            resolveTerrainTextureId(info.materialIds.getOrNull(i))
        } else {
            null
        }
        val mat = if (matId != null && peekMaterial != null) {
            requestMaterial?.invoke(matId)
            peekMaterial(matId)
        } else {
            null
        }
        val defFb = TerrainComposition.FALLBACK_COLORS[i]
        if (mat != null) {
            val baseTex = resolveTerrainTextureId(mat.textures[TextureSlot.BASE_COLOR])
            val baseR = DynamicSH.linearToSrgb(mat.baseColor.getOrElse(0) { 1f }.toDouble().coerceAtLeast(0.0)).toFloat()
            val baseG = DynamicSH.linearToSrgb(mat.baseColor.getOrElse(1) { 1f }.toDouble().coerceAtLeast(0.0)).toFloat()
            val baseB = DynamicSH.linearToSrgb(mat.baseColor.getOrElse(2) { 1f }.toDouble().coerceAtLeast(0.0)).toFloat()
            if (baseTex != null) {
                outDetailIds[i] = baseTex
                outFallbacks[i][0] = defFb[0]
                outFallbacks[i][1] = defFb[1]
                outFallbacks[i][2] = defFb[2]
                outBaseColorFactors[i][0] = baseR
                outBaseColorFactors[i][1] = baseG
                outBaseColorFactors[i][2] = baseB
            } else {
                outDetailIds[i] = FaceAppearance.NULL_ID
                outFallbacks[i][0] = baseR
                outFallbacks[i][1] = baseG
                outFallbacks[i][2] = baseB
                outBaseColorFactors[i][0] = 1f
                outBaseColorFactors[i][1] = 1f
                outBaseColorFactors[i][2] = 1f
            }
            val em = resolveTerrainEmissiveFactor(mat.emissive, mat.emissiveStrength)
            outEmissiveFactors[i][0] = DynamicSH.linearToSrgb(em[0].toDouble().coerceAtLeast(0.0)).toFloat()
            outEmissiveFactors[i][1] = DynamicSH.linearToSrgb(em[1].toDouble().coerceAtLeast(0.0)).toFloat()
            outEmissiveFactors[i][2] = DynamicSH.linearToSrgb(em[2].toDouble().coerceAtLeast(0.0)).toFloat()
        } else {
            val fallbackBase = if (matId != null && resolveMaterialBaseColor != null) {
                resolveTerrainTextureId(resolveMaterialBaseColor(matId))
            } else {
                null
            }
            outDetailIds[i] = fallbackBase
                ?: resolveTerrainTextureId(info.detailTextureIds.getOrNull(i))
                ?: FaceAppearance.NULL_ID
            outFallbacks[i][0] = defFb[0]
            outFallbacks[i][1] = defFb[1]
            outFallbacks[i][2] = defFb[2]
            outBaseColorFactors[i][0] = 1f
            outBaseColorFactors[i][1] = 1f
            outBaseColorFactors[i][2] = 1f
            outEmissiveFactors[i].fill(0f)
        }
        val rawDetailId = outDetailIds[i].takeUnless { it == FaceAppearance.NULL_ID }
        outDetailIds[i] = app.linkpoint.viewer.world.resolveRlvaTerrainDetailTextureId(
            baseTextureId = rawDetailId,
            override = rlvaCameraTextureOverride,
        ) ?: FaceAppearance.NULL_ID
    }
}

internal fun reconcileGlesTerrainDetailSlots(
    detailTextureIds: List<UUID>,
    detailGlIds: IntArray,
    detailApplied: BooleanArray,
    detailIds: Array<UUID?>,
    detailIsPreview: BooleanArray,
    resolveTexture: (UUID) -> Pair<Int, Boolean>?,
    detailFlipY: BooleanArray? = null,
    resolveTopDown: ((UUID) -> Boolean)? = null,
    onUnbindTexture: (UUID) -> Unit = {},
) {
    for (i in 0..3) {
        val id = detailTextureIds.getOrNull(i) ?: FaceAppearance.NULL_ID
        if (id == FaceAppearance.NULL_ID) {
            detailIds[i]?.let(onUnbindTexture)
            detailGlIds[i] = 0
            detailApplied[i] = false
            detailIds[i] = null
            detailIsPreview[i] = false
            detailFlipY?.set(i, false)
            continue
        }
        if (detailIds[i] != id) {
            detailIds[i]?.let(onUnbindTexture)
            detailGlIds[i] = 0
            detailApplied[i] = false
            detailIds[i] = id
            detailIsPreview[i] = false
            detailFlipY?.set(i, false)
        }
        if (detailApplied[i] && detailGlIds[i] != 0 && !detailIsPreview[i]) continue
        val resolved = resolveTexture(id)
        if (resolved == null || resolved.first == 0) {
            detailGlIds[i] = 0
            detailApplied[i] = false
            detailIsPreview[i] = false
            detailFlipY?.set(i, false)
            continue
        }
        val (glId, isPreview) = resolved
        detailGlIds[i] = glId
        detailApplied[i] = true
        detailIds[i] = id
        detailIsPreview[i] = isPreview
        detailFlipY?.set(i, resolveTopDown?.invoke(id) == true)
    }
}

internal fun handleGlesTerrainDetailTextureDestroy(
    oldGlId: Int,
    replacementGlId: Int?,
    detailGlIds: IntArray,
    detailApplied: BooleanArray,
    detailIds: Array<UUID?>,
    detailIsPreview: BooleanArray,
    detailFlipY: BooleanArray? = null,
    replacementFlipY: Boolean = false,
) {
    if (oldGlId == 0) return
    val validReplacement = replacementGlId?.takeIf { it != 0 }
    for (i in 0..3) {
        if (detailGlIds[i] == oldGlId) {
            if (validReplacement != null) {
                detailGlIds[i] = validReplacement
                detailApplied[i] = true
                detailIsPreview[i] = false
                detailFlipY?.set(i, replacementFlipY)
            } else {
                detailGlIds[i] = 0
                detailApplied[i] = false
                detailIds[i] = null
                detailIsPreview[i] = false
                detailFlipY?.set(i, false)
            }
        }
    }
}
