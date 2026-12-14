package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.core.scene.SceneStore
import java.util.UUID

/** Shared predictive texture preload scheduler and spare-budget preview-mip warmer. */
class SharedPredictivePreloadCoordinator(
    private val bgPrepWorker: BackgroundFramePrepWorker,
    private val preloader: PredictiveTexturePreloader,
    private val scene: SceneStore,
    private val selfIdProvider: () -> UUID?,
    private val sharedPool: SharedRenderResourcePool,
    private val textureFetcher: TextureFetcher,
    private val peekMaterial: (UUID) -> GltfMaterial?,
    private val prepareTopDownSlab: Boolean,
    private val maxWarmQueueSize: Int,
) {
    private val predictiveWarmQueue = ArrayDeque<BackgroundFramePrepWorker.QueuedPreloadRequest>()
    var lastScheduleNanos: Long = 0L
        private set

    fun clearWarmQueue() = predictiveWarmQueue.clear()

    fun clearAll() {
        predictiveWarmQueue.clear()
        bgPrepWorker.clearQueuedPreloadIds()
    }

    fun scheduleAsync(
        nowNanos: Long,
        allowed: Boolean,
        enabled: Boolean,
        pose: CameraPose,
        aspect: Float,
        fovDegrees: Float,
        drawDistanceMeters: Float,
        batterySaver: Boolean,
        isResidentFull: (UUID) -> Boolean,
    ) {
        if (!allowed || !enabled) return
        lastScheduleNanos = nowNanos
        val _ = bgPrepWorker.schedulePredictivePreload(
            preloader = preloader,
            pose = pose,
            aspect = aspect.coerceAtLeast(0.2f),
            viewportFovDegrees = fovDegrees,
            drawDistanceMeters = drawDistanceMeters,
            scene = scene,
            selfId = selfIdProvider(),
            nowMs = System.currentTimeMillis(),
            sharedPool = sharedPool,
            textureFetcher = textureFetcher,
            prepareTopDownSlab = prepareTopDownSlab,
            peekMaterial = peekMaterial,
            isTextureAlreadyReadyOrQueued = { id ->
                isResidentFull(id) || sharedPool.peekTexture(id) != null || sharedPool.streamState(id) != null || textureFetcher.hasAny(id)
            },
            requestMipWithHint = { req ->
                sharedPool.prefetchTextureMipAsync(
                    fetcher = textureFetcher,
                    id = req.textureId,
                    targetMaxDimension = req.targetMaxDimension,
                    priorityScore = req.priorityScore,
                    prepareTopDownSlab = prepareTopDownSlab,
                    usageHint = req.usageHint,
                )
            },
            batterySaver = batterySaver,
        )
    }

    /** Schedule preload planning, drain queued requests + hints, warm up to 2 preview mips, and return warmed count. */
    fun run(
        nowNanos: Long,
        allowed: Boolean,
        enabled: Boolean,
        pose: CameraPose,
        aspect: Float,
        fovDegrees: Float,
        drawDistanceMeters: Float,
        batterySaver: Boolean,
        isResidentFull: (UUID) -> Boolean,
        warmReadyPrefetches: (Int) -> Int,
        warmPreviewMip: (UUID) -> Boolean,
        recordPrefetchHint: (UUID, PredictiveTextureUsageHint) -> Unit = { _, _ -> },
        warmPreviewMipWithHint: ((UUID, PredictiveTextureUsageHint) -> Boolean)? = null,
        isResident: (UUID) -> Boolean,
    ): Int {
        if (!enabled) {
            bgPrepWorker.clearQueuedPreloadIds()
            return 0
        }
        scheduleAsync(nowNanos, allowed, enabled, pose, aspect, fovDegrees, drawDistanceMeters, batterySaver, isResidentFull)
        for (req in bgPrepWorker.drainQueuedPreloadRequests()) {
            recordPrefetchHint(req.textureId, req.usageHint)
            if (predictiveWarmQueue.size >= maxWarmQueueSize) {
                val _ = predictiveWarmQueue.removeFirst()
            }
            predictiveWarmQueue.addLast(req)
        }
        val streamerWarmed = warmReadyPrefetches(2)
        val maxWarm = (2 - streamerWarmed).coerceAtLeast(0)
        var warmQueueWarmed = 0
        if (maxWarm > 0 && predictiveWarmQueue.isNotEmpty()) {
            var inspected = 0
            val maxInspect = predictiveWarmQueue.size
            while (warmQueueWarmed < maxWarm && inspected < maxInspect && predictiveWarmQueue.isNotEmpty()) {
                inspected++
                val req = predictiveWarmQueue.removeFirst()
                val id = req.textureId
                if (isResidentFull(id)) continue
                val warmed = warmPreviewMipWithHint?.invoke(id, req.usageHint) ?: warmPreviewMip(id)
                if (warmed) {
                    warmQueueWarmed++
                } else if ((sharedPool.streamState(id) != null || textureFetcher.hasAny(id)) && !isResident(id)) {
                    predictiveWarmQueue.addLast(req)
                }
            }
        }
        return streamerWarmed + warmQueueWarmed
    }
}
