package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureOps
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PredictiveTextureUsageHint
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.ThermalHeadroomTier
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Lifecycle state of a texture managed by [SharedTextureStreamer]. */
enum class TextureStreamState {
    QUEUED,
    STREAMING,
    POOLED_PREVIEW,
    POOLED_FULL,
    FAILED,
}

/** Runtime Filament texture-preparation preferences propagated from [app.linkpoint.viewer.world.GpuTextures]. */
data class FilamentPreparationConfig(
    val preferCompactOpaqueRgb565: Boolean = false,
    val supportsSrgb8A8: Boolean = true,
    val supportsRgb565: Boolean = true,
    val enabled: Boolean = true,
)

/** Lock-free per-texture track snapshot exported by [SharedTextureStreamer.streamTrackSnapshots]. */
data class TextureStreamTrackSnapshot(
    val id: UUID,
    val priorityTier: Int,
    val distanceSq: Float,
    val targetMaxDimension: Int,
    val status: TextureStreamState,
    val isPreviewMip: Boolean,
)

/** Snapshot of async streaming & priority pre-fetch activity across the shared texture pool. */
data class SharedTextureStreamerStats(
    val queuedCount: Int,
    val activeCount: Int,
    val readyForGpuCount: Int,
    val readyForGpuBytes: Long,
    val asyncStreamsCompleted: Long,
    val asyncPrefetchesCompleted: Long,
    val failedStreams: Long,
    val workerPoolCoreSize: Int = 0,
    val workerPoolMaxSize: Int = 0,
)

/**
 * Coordinates asynchronous background texture decoding, off-thread pixel buffer preparation,
 * and priority-based pre-fetching for [SharedRenderResourcePool].
 *
 * Strictly orders visible viewport textures (`TIER_SELF_AVATAR` -> `TIER_OTHER_AVATAR_OR_HUD` ->
 * `TIER_WORLD_NEAR` -> `TIER_WORLD_DISTANT`) ahead of outer-frustum predictive pre-fetches
 * (`TIER_PREVIEW_MIP`), and stages decoded entries into a priority [readyForGpuQueue] so both
 * Filament and OpenGL ES upload visible textures into GPU memory before drawing.
 */
class SharedTextureStreamer internal constructor(
    private val pool: SharedRenderResourcePool,
    private val workerExecutor: ExecutorService = createWorkerExecutor(
        workerCountForDeviceTier(DeviceTier.STANDARD),
    ),
    private val ownsExecutor: Boolean = true,
) {
    private data class StreamTrack(
        val id: UUID,
        val usage: TextureUsage,
        @Volatile var priorityTier: Int,
        @Volatile var distanceSq: Float,
        @Volatile var targetMaxDimension: Int,
        @Volatile var highPriority: Boolean,
        @Volatile var isPrefetchOnly: Boolean,
        @Volatile var status: TextureStreamState,
        @Volatile var activeDispatchedDim: Int = 0,
        @Volatile var usageHint: PredictiveTextureUsageHint? = null,
        @Volatile var allowCompactRgb565: Boolean = true,
    )

    private val pendingQueue = PriorityTextureLoadQueue()
    private val readyForGpuQueue = PriorityTextureLoadQueue()
    private val readyBytesLock = Any()
    private val workerPoolResizeLock = Any()
    private val completionLocks = Array(COMPLETION_LOCK_STRIPES) { Any() }
    private val readyEntryBytes = HashMap<SharedTextureKey, Long>()
    private var _readyForGpuBytes: Long = 0L

    @Volatile var maxReadyForGpuBytes: Long = capForTexturePoolBytes(pool.maxTexturePoolBytes)

    @Volatile private var filamentPrepConfig: FilamentPreparationConfig = FilamentPreparationConfig()
    private val tracks = ConcurrentHashMap<SharedTextureKey, StreamTrack>()
    private val activeKeys = ConcurrentHashMap.newKeySet<SharedTextureKey>()

    /** Update off-thread Filament staging preparation flags from [app.linkpoint.viewer.world.GpuTextures] or disable for OpenGL ES. */
    fun updateFilamentPreparationConfig(
        preferCompactOpaqueRgb565: Boolean = filamentPrepConfig.preferCompactOpaqueRgb565,
        supportsSrgb8A8: Boolean = filamentPrepConfig.supportsSrgb8A8,
        supportsRgb565: Boolean = filamentPrepConfig.supportsRgb565,
        enabled: Boolean = true,
    ) {
        val current = filamentPrepConfig
        if (current.preferCompactOpaqueRgb565 != preferCompactOpaqueRgb565 ||
            current.supportsSrgb8A8 != supportsSrgb8A8 ||
            current.supportsRgb565 != supportsRgb565 ||
            current.enabled != enabled
        ) {
            filamentPrepConfig = FilamentPreparationConfig(
                preferCompactOpaqueRgb565 = preferCompactOpaqueRgb565,
                supportsSrgb8A8 = supportsSrgb8A8,
                supportsRgb565 = supportsRgb565,
                enabled = enabled,
            )
        }
    }

    /** Current off-thread Filament staging preparation preferences. */
    fun currentFilamentPreparationConfig(): FilamentPreparationConfig = filamentPrepConfig

    /**
     * Dynamically resize the owned worker pool to [maxWorkers] (clamped to
     * [MIN_WORKER_THREADS]..[MAX_WORKER_THREADS]).
     * No-op when an external [workerExecutor] was injected (`ownsExecutor == false`).
     */
    internal fun updateWorkerCount(maxWorkers: Int) {
        if (!ownsExecutor) return
        val poolExecutor = workerExecutor as? ThreadPoolExecutor ?: return
        val targetWorkers = maxWorkers.coerceIn(MIN_WORKER_THREADS, MAX_WORKER_THREADS)
        synchronized(workerPoolResizeLock) {
            if (poolExecutor.isShutdown) return
            if (targetWorkers > poolExecutor.maximumPoolSize) {
                poolExecutor.maximumPoolSize = targetWorkers
                poolExecutor.corePoolSize = targetWorkers
            } else {
                poolExecutor.corePoolSize = targetWorkers
                poolExecutor.maximumPoolSize = targetWorkers
            }
        }
    }

    /**
     * Dynamically resize the owned worker pool when the active [DeviceTier] changes.
     * No-op when an external [workerExecutor] was injected (`ownsExecutor == false`).
     */
    internal fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        updateWorkerCount(workerCountForDeviceTier(deviceTier, availableProcessors))
    }

    /**
     * Dynamically resize the owned worker pool from [deviceTier], [thermalTier], and
     * [effectiveBatterySaver].
     * No-op when an external [workerExecutor] was injected (`ownsExecutor == false`).
     */
    internal fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        thermalTier: ThermalHeadroomTier,
        effectiveBatterySaver: Boolean,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        updateWorkerCount(
            SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                deviceTier = deviceTier,
                thermalTier = thermalTier,
                effectiveBatterySaver = effectiveBatterySaver,
                availableProcessors = availableProcessors,
            ),
        )
    }

    internal fun currentWorkerPoolCoreSize(): Int = (workerExecutor as? ThreadPoolExecutor)?.corePoolSize ?: 0

    internal fun currentWorkerPoolMaxSize(): Int = (workerExecutor as? ThreadPoolExecutor)?.maximumPoolSize ?: 0

    internal fun allowsWorkerCoreThreadTimeOut(): Boolean = (workerExecutor as? ThreadPoolExecutor)?.allowsCoreThreadTimeOut() ?: false

    internal fun pendingWorkerTaskCount(): Int = (workerExecutor as? ThreadPoolExecutor)?.queue?.size ?: 0

    internal fun isPriorityWorkerQueue(): Boolean = (workerExecutor as? ThreadPoolExecutor)?.queue is PriorityBlockingQueue<*>

    internal fun awaitWorkerTermination(timeout: Long, unit: TimeUnit): Boolean = workerExecutor.awaitTermination(timeout, unit)

    private fun completionLockFor(key: SharedTextureKey): Any = completionLocks[(key.hashCode() and Int.MAX_VALUE) % completionLocks.size]

    private val completedStreams = AtomicLong(0L)
    private val completedPrefetches = AtomicLong(0L)
    private val failedCount = AtomicLong(0L)
    private val preparationSequence = AtomicLong(0L)

    private fun currentEpoch(): Long = pool.currentTextureEpoch()

    // Null and BoM sentinel ids never name a fetchable texture: every
    // streamer path (reads, queueing, dispatch) fails closed for them,
    // not just request/prefetch. Removal paths stay unguarded so a
    // legacy poisoned track/queue entry can still be cleaned up.
    private fun isNonFetchableId(id: UUID): Boolean = id == FaceAppearance.NULL_ID || AvatarTextureSlots.isBomSentinel(id)

    /** Current bytes of unread decoded textures waiting in [readyForGpuQueue]. */
    val readyForGpuBytes: Long
        get() = synchronized(readyBytesLock) { _readyForGpuBytes }

    @Volatile
    var onTexturePooled: ((UUID, SharedTextureEntry) -> Unit)? = null
    internal var onTextureFailed: ((UUID) -> Unit)? = null
    internal var onWorkerTaskQueued: ((Int) -> Unit)? = null

    fun streamState(id: UUID, usage: TextureUsage): TextureStreamState? = if (isNonFetchableId(id)) {
        null
    } else {
        tracks[SharedTextureKey(id, usage)]?.status
    }

    fun streamState(id: UUID): TextureStreamState? {
        if (isNonFetchableId(id)) return null
        var fallback: TextureStreamState? = null
        for (usage in TextureUsage.entries) {
            val status = tracks[SharedTextureKey(id, usage)]?.status ?: continue
            if (status != TextureStreamState.FAILED) return status
            fallback = status
        }
        return fallback
    }

    /**
     * Request a texture stream for a visible (or soon-to-be-drawn) object.
     *
     * Returns an already-pooled [SharedTextureEntry] immediately if present (which may be a
     * lower-resolution preview mip while a higher-resolution decode continues asynchronously).
     */
    fun requestStreamAsync(
        fetcher: TextureFetcher,
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int = fetcher.maxDimension,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        enqueueGpuUploadIfPooled: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        allowCompactRgb565: Boolean = true,
    ): SharedTextureEntry? {
        if (isNonFetchableId(id)) return null
        val key = SharedTextureKey(id, usage)
        val safeTarget = targetMaxDimension.coerceIn(TextureFetcher.MIN_PRELOAD_MIP_DIM.coerceAtMost(fetcher.maxDimension), fetcher.maxDimension.coerceAtLeast(1))
        val safeDistSq = if (distanceSq.isFinite() && distanceSq >= 0f) distanceSq else 0f
        var currentPooled = pool.peekTexture(id, usage)
        if (currentPooled != null && !currentPooled.data.isPreviewMip && currentPooled.data.targetMaxDimension >= safeTarget) {
            if (enqueueGpuUploadIfPooled) {
                val _ = enqueueReadyForGpuBounded(
                    id = id,
                    usage = usage,
                    priorityTier = priorityTier,
                    distanceSq = safeDistSq,
                    targetMaxDimension = currentPooled.data.targetMaxDimension,
                    highPriority = highPriority,
                    entryBytes = currentPooled.totalBytes,
                )
            }
            tracks[key]?.status = TextureStreamState.POOLED_FULL
            return pool.getTexture(id, usage)
        }

        // Non-blocking check if fetcher already finished decoding in memory.
        val alreadyFull = fetcher.peek(id, usage)
        if (alreadyFull != null && !alreadyFull.isPreviewMip && alreadyFull.targetMaxDimension >= safeTarget) {
            val stored = pool.putTexture(id, alreadyFull)
            if (pool.peekTexture(id, usage)?.data === alreadyFull) {
                fetcher.release(id, usage)
            }
            tracks[key]?.status = TextureStreamState.POOLED_FULL
            if (enqueueGpuUploadIfPooled) {
                val _ = enqueueReadyForGpuBounded(
                    id = id,
                    usage = usage,
                    priorityTier = priorityTier,
                    distanceSq = safeDistSq,
                    targetMaxDimension = alreadyFull.targetMaxDimension,
                    highPriority = highPriority,
                    entryBytes = stored.totalBytes,
                )
            }
            val _ = completedStreams.incrementAndGet()
            return stored
        }

        if (currentPooled != null && enqueueGpuUploadIfPooled) {
            val _ = enqueueReadyForGpuBounded(
                id = id,
                usage = usage,
                priorityTier = priorityTier,
                distanceSq = safeDistSq,
                targetMaxDimension = currentPooled.data.targetMaxDimension,
                highPriority = highPriority,
                entryBytes = currentPooled.totalBytes,
            )
        } else if (currentPooled == null) {
            fetcher.peekMip(id, usage)?.let { mip ->
                val storedMip = pool.putTexture(id, mip)
                if (pool.peekTexture(id, usage)?.data === mip) {
                    fetcher.releaseMip(id, usage)
                }
                if (enqueueGpuUploadIfPooled) {
                    val _ = enqueueReadyForGpuBounded(
                        id = id,
                        usage = usage,
                        priorityTier = priorityTier,
                        distanceSq = safeDistSq,
                        targetMaxDimension = mip.targetMaxDimension,
                        highPriority = highPriority,
                        entryBytes = storedMip.totalBytes,
                    )
                }
                currentPooled = storedMip
            }
        }

        val existingTrack = tracks[key]
        if (existingTrack != null) {
            if (existingTrack.status == TextureStreamState.FAILED) {
                if (fetcher.failure(id, usage) != null) return currentPooled
                existingTrack.status = TextureStreamState.QUEUED
                existingTrack.activeDispatchedDim = 0
            }
            val upgradedNeed = safeTarget > existingTrack.targetMaxDimension ||
                priorityTier < existingTrack.priorityTier ||
                existingTrack.isPrefetchOnly
            existingTrack.priorityTier = minOf(existingTrack.priorityTier, priorityTier)
            existingTrack.distanceSq = minOf(existingTrack.distanceSq, safeDistSq)
            existingTrack.targetMaxDimension = maxOf(existingTrack.targetMaxDimension, safeTarget)
            existingTrack.highPriority = existingTrack.highPriority || highPriority
            existingTrack.isPrefetchOnly = false
            if (!allowCompactRgb565) {
                existingTrack.allowCompactRgb565 = false
            }
            if (!upgradedNeed && existingTrack.status == TextureStreamState.STREAMING && existingTrack.activeDispatchedDim >= safeTarget) {
                return currentPooled
            }
            if (existingTrack.status == TextureStreamState.STREAMING && existingTrack.activeDispatchedDim >= existingTrack.targetMaxDimension) {
                return currentPooled
            }
            existingTrack.status = TextureStreamState.QUEUED
        } else {
            // If a non-normal visible request arrives while a queued prefetch-only track exists
            // for the alternate non-normal usage (SRGB_COLOR <-> LINEAR_DATA), promote it so we
            // preserve any allowCompactRgb565=false usageHint and avoid dispatching a redundant
            // preview-mip prefetch alongside the visible full-res decode.
            var adoptedHint: PredictiveTextureUsageHint? = null
            if (!usage.isTangentNormalMap) {
                val altUsage = if (usage == TextureUsage.SRGB_COLOR) TextureUsage.LINEAR_DATA else TextureUsage.SRGB_COLOR
                val altKey = SharedTextureKey(id, altUsage)
                val altTrack = tracks[altKey]
                if (altTrack != null && altTrack.isPrefetchOnly && altTrack.status == TextureStreamState.QUEUED) {
                    if (tracks.remove(altKey, altTrack)) {
                        val _ = pendingQueue.remove(id, altUsage)
                        adoptedHint = altTrack.usageHint
                    }
                }
            }
            tracks[key] = StreamTrack(
                id = id,
                usage = usage,
                priorityTier = priorityTier,
                distanceSq = safeDistSq,
                targetMaxDimension = safeTarget,
                highPriority = highPriority,
                isPrefetchOnly = false,
                status = if (currentPooled?.data?.isPreviewMip == true) TextureStreamState.POOLED_PREVIEW else TextureStreamState.QUEUED,
                usageHint = adoptedHint,
                allowCompactRgb565 = allowCompactRgb565,
            )
        }
        pendingQueue.enqueue(id, priorityTier, safeDistSq, safeTarget, highPriority, usage = usage)
        return currentPooled
    }

    /**
     * Enqueue a lower-priority predictive mip pre-fetch for an object approaching the viewport.
     * Returns `true` if newly queued (never duplicates active/pooled entries or preempts visible textures).
     */
    fun prefetchMipAsync(
        fetcher: TextureFetcher,
        id: UUID,
        targetMaxDimension: Int = TextureFetcher.DEFAULT_PRELOAD_MIP_DIM,
        priorityScore: Float = 0f,
        usageHint: PredictiveTextureUsageHint? = null,
    ): Boolean {
        if (isNonFetchableId(id)) return false
        val usage = if (usageHint?.wantsSrgb == true && !usageHint.wantsLinear) {
            TextureUsage.SRGB_COLOR
        } else {
            TextureUsage.LINEAR_DATA
        }
        val key = SharedTextureKey(id, usage)
        if (pool.peekTexture(id, usage) != null) return false
        val existing = tracks[key]
        var mergedUsageHint = usageHint
        if (existing != null) {
            if (usageHint != null) {
                mergedUsageHint = existing.usageHint?.merge(usageHint) ?: usageHint
                existing.usageHint = mergedUsageHint
            } else {
                mergedUsageHint = existing.usageHint
            }
            if (existing.status != TextureStreamState.FAILED || fetcher.failure(id, usage) != null) {
                return false
            }
        }
        if (fetcher.hasAny(id)) return false
        val safeTarget = targetMaxDimension.coerceIn(
            TextureFetcher.MIN_PRELOAD_MIP_DIM.coerceAtMost(fetcher.maxDimension),
            fetcher.maxDimension.coerceAtLeast(1),
        )
        val safeScore = if (priorityScore.isFinite() && priorityScore >= 0f) priorityScore else 0f
        tracks[key] = StreamTrack(
            id = id,
            usage = usage,
            priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
            distanceSq = safeScore,
            targetMaxDimension = safeTarget,
            highPriority = false,
            isPrefetchOnly = true,
            status = TextureStreamState.QUEUED,
            usageHint = mergedUsageHint,
        )
        pendingQueue.enqueue(
            id = id,
            priorityTier = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
            distanceSq = safeScore,
            targetMaxDimension = safeTarget,
            highPriority = false,
            usageHint = mergedUsageHint,
            usage = usage,
        )
        return true
    }

    /**
     * Dispatch queued async texture decodes in strict priority order.
     *
     * Visible requirements (`priorityTier <= TIER_WORLD_DISTANT`) always dispatch ahead of
     * predictive pre-fetches; outer-frustum pre-fetches pause when [maxConcurrentPrefetchActive]
     * streams are already in flight so viewport textures never contend with background preloads.
     */
    fun pumpAsyncStreams(
        fetcher: TextureFetcher,
        maxDispatches: Int = DEFAULT_MAX_DISPATCHES,
        maxConcurrentPrefetchActive: Int = DEFAULT_MAX_CONCURRENT_PREFETCH_ACTIVE,
    ): Int {
        if (maxDispatches <= 0) return 0
        if (readyForGpuBytes >= maxReadyForGpuBytes) return 0
        var dispatched = 0
        while (dispatched < maxDispatches) {
            if (readyForGpuBytes >= maxReadyForGpuBytes) break
            val req = pendingQueue.pollNext() ?: break
            val key = req.key
            if (isNonFetchableId(req.id)) {
                val _ = tracks.remove(key)
                val _ = activeKeys.remove(key)
                continue
            }
            val isPrefetchTier = req.priorityTier >= PriorityTextureLoadQueue.TIER_PREVIEW_MIP
            if (isPrefetchTier && activeKeys.size >= maxConcurrentPrefetchActive) {
                pendingQueue.enqueue(
                    req.id,
                    req.priorityTier,
                    req.distanceSq,
                    req.targetMaxDimension,
                    req.highPriority,
                    usageHint = req.usageHint,
                    usage = req.usage,
                )
                break
            }
            val track = tracks[key]
            val usage = req.usage
            val pooled = pool.peekTexture(req.id, usage)
            if (pooled != null && !pooled.data.isPreviewMip && pooled.data.targetMaxDimension >= req.targetMaxDimension) {
                track?.status = TextureStreamState.POOLED_FULL
                val _ = enqueueReadyForGpuBounded(
                    id = req.id,
                    usage = usage,
                    priorityTier = req.priorityTier,
                    distanceSq = req.distanceSq,
                    targetMaxDimension = pooled.data.targetMaxDimension,
                    highPriority = req.highPriority,
                    entryBytes = pooled.totalBytes,
                    usageHint = track?.usageHint ?: req.usageHint,
                )
                continue
            }
            if (isPrefetchTier && pooled != null) {
                track?.status = if (pooled.data.isPreviewMip) TextureStreamState.POOLED_PREVIEW else TextureStreamState.POOLED_FULL
                continue
            }
            if (track != null && track.status == TextureStreamState.STREAMING && track.activeDispatchedDim >= req.targetMaxDimension) {
                continue
            }

            if (track != null) {
                track.status = TextureStreamState.STREAMING
                track.activeDispatchedDim = req.targetMaxDimension
            }
            val _ = activeKeys.add(key)

            val dispatchEpoch = currentEpoch()
            val started = if (isPrefetchTier) {
                fetcher.observeMipAsync(
                    id = req.id,
                    targetMaxDimension = req.targetMaxDimension,
                    usage = usage,
                    onReady = { decoded -> onDecodedReady(fetcher, req, decoded, isPrefetch = true, dispatchEpoch = dispatchEpoch) },
                    onFailed = { onStreamFailed(key, dispatchEpoch) },
                )
            } else {
                fetcher.observeFullAsync(
                    id = req.id,
                    targetMaxDimension = req.targetMaxDimension,
                    highPriority = req.highPriority,
                    usage = usage,
                    isDistant = req.priorityTier >= PriorityTextureLoadQueue.TIER_WORLD_DISTANT,
                    onReady = { decoded -> onDecodedReady(fetcher, req, decoded, isPrefetch = false, dispatchEpoch = dispatchEpoch) },
                    onFailed = { onStreamFailed(key, dispatchEpoch) },
                )
            }
            if (started) {
                dispatched++
            } else if (dispatchEpoch == currentEpoch()) {
                val _ = activeKeys.remove(key)
                if (track != null) track.status = TextureStreamState.QUEUED
            }
        }
        return dispatched
    }

    /** Promote an already-pooled texture into the GPU upload queue if present in RAM. */
    fun enqueueReadyForGpuIfPooled(
        id: UUID,
        priorityTier: Int,
        distanceSq: Float,
        highPriority: Boolean = priorityTier <= PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
        usageHint: PredictiveTextureUsageHint? = null,
        usage: TextureUsage? = null,
    ): Boolean {
        if (isNonFetchableId(id)) return false
        val entry = if (usage != null) pool.peekTexture(id, usage) else pool.peekTexture(id)
        if (entry == null) return false
        val resolvedUsage = usage ?: entry.data.usage
        val effectiveHint = usageHint ?: tracks[SharedTextureKey(id, resolvedUsage)]?.usageHint
        return enqueueReadyForGpuBounded(
            id = id,
            usage = resolvedUsage,
            priorityTier = priorityTier,
            distanceSq = distanceSq,
            targetMaxDimension = entry.data.targetMaxDimension,
            highPriority = highPriority,
            entryBytes = entry.totalBytes,
            usageHint = effectiveHint,
        )
    }

    /**
     * Drain decoded pooled textures waiting for GPU upload in strict `(priorityTier, distanceSq)`
     * order within caller's budget. Runs [consumer] outside locks on the active GL/Filament thread.
     */
    inline fun drainReadyForGpu(
        maxItems: Int,
        maxPriorityTier: Int = PriorityTextureLoadQueue.TIER_PREVIEW_MIP,
        crossinline shouldContinue: () -> Boolean,
        crossinline consumer: (PriorityTextureLoadQueue.Request, SharedTextureEntry) -> Boolean,
    ): Int {
        if (maxItems <= 0) return 0
        var uploaded = 0
        while (uploaded < maxItems && shouldContinue()) {
            val req = pollNextReadyForGpu(maxPriorityTier) ?: break
            val entry = peekReadyEntry(req.id, req.usage) ?: continue
            uploaded++
            if (!consumer(req, entry)) break
        }
        return uploaded
    }

    fun pollNextReadyForGpu(maxPriorityTier: Int = PriorityTextureLoadQueue.TIER_PREVIEW_MIP): PriorityTextureLoadQueue.Request? {
        while (true) {
            val req = readyForGpuQueue.pollNext(maxPriorityTier) ?: return null
            untrackReadyBytes(req.key)
            if (!isNonFetchableId(req.id)) return req
        }
    }

    fun requeueReadyForGpu(req: PriorityTextureLoadQueue.Request) {
        val entryBytes = pool.peekTexture(req.id, req.usage)?.totalBytes ?: 0L
        val _ = enqueueReadyForGpuBounded(
            id = req.id,
            usage = req.usage,
            priorityTier = req.priorityTier,
            distanceSq = req.distanceSq,
            targetMaxDimension = req.targetMaxDimension,
            highPriority = req.highPriority,
            entryBytes = entryBytes,
            usageHint = req.usageHint,
        )
    }

    internal fun onTextureConsumed(key: SharedTextureKey) {
        val _ = readyForGpuQueue.remove(key.id, key.usage)
        untrackReadyBytes(key)
        if (!activeKeys.contains(key)) {
            val _ = tracks.remove(key)
        }
    }

    internal fun onTextureConsumed(id: UUID) {
        for (usage in TextureUsage.entries) {
            onTextureConsumed(SharedTextureKey(id, usage))
        }
    }

    /**
     * Synchronize ready-queue accounting when [SharedRenderResourcePool] evicts [key] to stay
     * within its texture pool budget. Must be invoked outside `SharedRenderResourcePool.textureLock`
     * and never calls back into `pool.evictUnpinnedTexture`.
     */
    internal fun onTextureEvictedFromPool(key: SharedTextureKey) {
        val _ = readyForGpuQueue.remove(key.id, key.usage)
        untrackReadyBytes(key)
        if (!activeKeys.contains(key)) {
            val _ = tracks.remove(key)
        }
    }

    /**
     * Resize [maxReadyForGpuBytes] when [SharedRenderResourcePool]'s texture pool budget changes
     * and immediately evict lowest-priority excess queued entries. Must be invoked outside
     * `SharedRenderResourcePool.textureLock`.
     */
    internal fun updateMaxReadyForGpuBytes(newCapBytes: Long) {
        val clamped = newCapBytes.coerceAtLeast(SharedRenderResourcePool.MIN_POOL_BYTES)
        maxReadyForGpuBytes = clamped
        val evictedKeys = ArrayList<SharedTextureKey>()
        synchronized(readyBytesLock) {
            while (_readyForGpuBytes > clamped) {
                val victim = readyForGpuQueue.pollLowestPriority() ?: break
                val victimKey = victim.key
                val victimBytes = readyEntryBytes.remove(victimKey) ?: 0L
                _readyForGpuBytes = (_readyForGpuBytes - victimBytes).coerceAtLeast(0L)
                evictedKeys += victimKey
            }
        }
        for (victimKey in evictedKeys) {
            val _ = pool.evictUnpinnedTexture(victimKey)
            if (!activeKeys.contains(victimKey)) {
                val _ = tracks.remove(victimKey)
            }
        }
    }

    internal fun onTexturePurged(key: SharedTextureKey) {
        val _ = pendingQueue.remove(key.id, key.usage)
        val _ = readyForGpuQueue.remove(key.id, key.usage)
        untrackReadyBytes(key)
        val _ = tracks.remove(key)
        val _ = activeKeys.remove(key)
    }

    internal fun onTexturePurged(id: UUID) {
        for (usage in TextureUsage.entries) {
            onTexturePurged(SharedTextureKey(id, usage))
        }
    }

    fun isVisibleTrack(id: UUID, usage: TextureUsage): Boolean = !isNonFetchableId(id) && (tracks[SharedTextureKey(id, usage)]?.let { !it.isPrefetchOnly } ?: false)

    fun isVisibleTrack(id: UUID): Boolean {
        if (isNonFetchableId(id)) return false
        for (usage in TextureUsage.entries) {
            if (tracks[SharedTextureKey(id, usage)]?.let { !it.isPrefetchOnly } == true) return true
        }
        return false
    }

    fun peekReadyEntry(id: UUID, usage: TextureUsage): SharedTextureEntry? = pool.peekTexture(id, usage)

    fun peekReadyEntry(id: UUID): SharedTextureEntry? = pool.peekTexture(id)

    private fun enqueueReadyForGpuBounded(
        id: UUID,
        usage: TextureUsage,
        priorityTier: Int,
        distanceSq: Float,
        targetMaxDimension: Int,
        highPriority: Boolean,
        entryBytes: Long,
        usageHint: PredictiveTextureUsageHint? = null,
        expectedEpoch: Long? = null,
        expectedData: TextureData? = null,
    ): Boolean {
        if (isNonFetchableId(id)) return false
        if (expectedEpoch != null && expectedEpoch != currentEpoch()) return false
        val key = SharedTextureKey(id, usage)
        val safeBytes = entryBytes.coerceAtLeast(0L)
        val evictedKeys = ArrayList<SharedTextureKey>()
        synchronized(readyBytesLock) {
            if (expectedEpoch != null && expectedEpoch != currentEpoch()) return false
            if (expectedData != null && pool.peekTexture(id, usage)?.data !== expectedData) return false
            readyForGpuQueue.enqueue(id, priorityTier, distanceSq, targetMaxDimension, highPriority, usageHint = usageHint, usage = usage)
            val prev = readyEntryBytes.put(key, safeBytes) ?: 0L
            _readyForGpuBytes = (_readyForGpuBytes - prev + safeBytes).coerceAtLeast(0L)
            val cap = maxReadyForGpuBytes.coerceAtLeast(SharedRenderResourcePool.MIN_POOL_BYTES)
            while (_readyForGpuBytes > cap) {
                val victim = readyForGpuQueue.pollLowestPriority(excludeKey = key) ?: break
                val victimKey = victim.key
                val victimBytes = readyEntryBytes.remove(victimKey) ?: 0L
                _readyForGpuBytes = (_readyForGpuBytes - victimBytes).coerceAtLeast(0L)
                evictedKeys += victimKey
            }
        }
        for (victimKey in evictedKeys) {
            if (expectedEpoch != null && expectedEpoch != currentEpoch()) break
            val _ = pool.evictUnpinnedTexture(victimKey)
            if (!activeKeys.contains(victimKey)) {
                val _ = tracks.remove(victimKey)
            }
        }
        return true
    }

    private fun untrackReadyBytes(key: SharedTextureKey) {
        synchronized(readyBytesLock) {
            val removed = readyEntryBytes.remove(key) ?: 0L
            if (removed > 0L) {
                _readyForGpuBytes = (_readyForGpuBytes - removed).coerceAtLeast(0L)
            }
        }
    }

    private fun onDecodedReady(
        fetcher: TextureFetcher,
        req: PriorityTextureLoadQueue.Request,
        decoded: TextureData,
        isPrefetch: Boolean,
        dispatchEpoch: Long,
    ) {
        if (dispatchEpoch != currentEpoch() || isNonFetchableId(req.id)) return
        val key = req.key
        val submitTrack = tracks[key]
        val submitTier = submitTrack?.priorityTier ?: req.priorityTier
        val submitDistSq = submitTrack?.distanceSq ?: req.distanceSq
        submitOffThread(priorityTier = submitTier, distanceSq = submitDistSq) {
            if (dispatchEpoch != currentEpoch()) return@submitOffThread
            val trackForPrep = tracks[key]
            val allowCompact = (trackForPrep?.allowCompactRgb565 != false) &&
                (trackForPrep?.usageHint?.allowCompactRgb565 != false) &&
                (req.usageHint?.allowCompactRgb565 != false)
            val prepConfig = filamentPrepConfig
            val prepared = prepareFilamentTexture(
                decoded = decoded,
                allowCompactRgb565 = allowCompact,
                config = prepConfig,
            )
            if (dispatchEpoch != currentEpoch()) return@submitOffThread
            val committedEntry: SharedTextureEntry = synchronized(completionLockFor(key)) {
                if (dispatchEpoch != currentEpoch()) return@submitOffThread
                val shouldDropRawLevels = prepConfig.enabled &&
                    prepared != null &&
                    !pool.isBackendSwapPinned &&
                    !decoded.isPreviewMip
                val dataToStore = if (shouldDropRawLevels) stripRawLevels(decoded) else decoded
                val stored = pool.putTextureIfEpochMatches(req.id, dataToStore, dispatchEpoch, prepared)
                    ?: return@submitOffThread
                if (dispatchEpoch != currentEpoch()) return@submitOffThread
                if (stored.data !== dataToStore) {
                    if (dispatchEpoch != currentEpoch()) return@submitOffThread
                    if (decoded.isPreviewMip) fetcher.releaseMip(req.id, decoded.usage) else fetcher.release(req.id, decoded.usage)
                    if (!decoded.isPreviewMip || (isPrefetch && tracks[key]?.status != TextureStreamState.STREAMING)) {
                        val _ = activeKeys.remove(key)
                    }
                    return@submitOffThread
                }
                if (pool.peekTexture(req.id, dataToStore.usage)?.data === dataToStore && dispatchEpoch == currentEpoch()) {
                    if (decoded.isPreviewMip) fetcher.releaseMip(req.id, decoded.usage) else fetcher.release(req.id, decoded.usage)
                }
                if (dispatchEpoch != currentEpoch()) return@submitOffThread
                tracks[key]?.let { t ->
                    val latestFull = !stored.data.isPreviewMip
                    if (latestFull) {
                        t.status = TextureStreamState.POOLED_FULL
                        val _ = activeKeys.remove(key)
                    } else if (t.status != TextureStreamState.POOLED_FULL) {
                        t.status = TextureStreamState.POOLED_PREVIEW
                    }
                } ?: run {
                    if (!decoded.isPreviewMip) {
                        val _ = activeKeys.remove(key)
                    }
                }
                if (dispatchEpoch != currentEpoch()) return@submitOffThread
                if (isPrefetch) {
                    if (tracks[key]?.status != TextureStreamState.STREAMING) {
                        val _ = activeKeys.remove(key)
                    }
                    val _ = completedPrefetches.incrementAndGet()
                } else {
                    val _ = completedStreams.incrementAndGet()
                }
                val currentTrack = tracks[key]
                val effectiveTier = currentTrack?.priorityTier ?: req.priorityTier
                val effectiveDistSq = currentTrack?.distanceSq ?: req.distanceSq
                val effectiveHighPrio = currentTrack?.highPriority ?: req.highPriority
                val effectiveHint = currentTrack?.usageHint ?: req.usageHint
                val enqueued = enqueueReadyForGpuBounded(
                    id = req.id,
                    usage = dataToStore.usage,
                    priorityTier = effectiveTier,
                    distanceSq = effectiveDistSq,
                    targetMaxDimension = decoded.targetMaxDimension,
                    highPriority = effectiveHighPrio,
                    entryBytes = stored.totalBytes,
                    usageHint = effectiveHint,
                    expectedEpoch = dispatchEpoch,
                    expectedData = dataToStore,
                )
                if (!enqueued || dispatchEpoch != currentEpoch()) return@submitOffThread
                stored
            }
            if (dispatchEpoch != currentEpoch()) return@submitOffThread
            onTexturePooled?.invoke(req.id, committedEntry)
        }
    }

    private fun onStreamFailed(key: SharedTextureKey, dispatchEpoch: Long) {
        if (dispatchEpoch != currentEpoch() || isNonFetchableId(key.id)) return
        val _ = activeKeys.remove(key)
        tracks[key]?.status = TextureStreamState.FAILED
        val _ = failedCount.incrementAndGet()
        onTextureFailed?.invoke(key.id)
    }

    private fun submitOffThread(
        priorityTier: Int,
        distanceSq: Float,
        task: () -> Unit,
    ) {
        val safeDistSq = if (distanceSq.isFinite() && distanceSq >= 0f) distanceSq else 0f
        val priorityTask = PriorityPreparationTask(
            priorityTier = priorityTier,
            distanceSq = safeDistSq,
            sequence = preparationSequence.getAndIncrement(),
            action = task,
        )
        runCatching {
            if (!workerExecutor.isShutdown) {
                workerExecutor.execute(priorityTask)
                onWorkerTaskQueued?.invoke(pendingWorkerTaskCount())
            } else {
                task()
            }
        }.onFailure {
            task()
        }
    }

    fun clear() {
        val _ = pool.advanceTextureEpoch()
        pendingQueue.clear()
        synchronized(readyBytesLock) {
            readyForGpuQueue.clear()
            readyEntryBytes.clear()
            _readyForGpuBytes = 0L
        }
        tracks.clear()
        activeKeys.clear()
    }

    fun shutdown() {
        clear()
        if (ownsExecutor) {
            workerExecutor.shutdownNow()
        }
    }

    fun stats(): SharedTextureStreamerStats = SharedTextureStreamerStats(
        queuedCount = pendingQueue.pendingCount,
        activeCount = activeKeys.size,
        readyForGpuCount = readyForGpuQueue.pendingCount,
        readyForGpuBytes = readyForGpuBytes,
        asyncStreamsCompleted = completedStreams.get(),
        asyncPrefetchesCompleted = completedPrefetches.get(),
        failedStreams = failedCount.get(),
        workerPoolCoreSize = currentWorkerPoolCoreSize(),
        workerPoolMaxSize = currentWorkerPoolMaxSize(),
    )

    /**
     * Thread-safe, lock-free snapshot of currently tracked streaming textures read directly from
     * the concurrent [tracks] map without acquiring render-thread or pool locks.
     */
    fun streamTrackSnapshots(): List<TextureStreamTrackSnapshot> {
        if (tracks.isEmpty()) return emptyList()
        val result = ArrayList<TextureStreamTrackSnapshot>(tracks.size)
        for (track in tracks.values) {
            val state = track.status
            result.add(
                TextureStreamTrackSnapshot(
                    id = track.id,
                    priorityTier = track.priorityTier,
                    distanceSq = track.distanceSq,
                    targetMaxDimension = track.targetMaxDimension,
                    status = state,
                    isPreviewMip = state == TextureStreamState.POOLED_PREVIEW,
                ),
            )
        }
        return result
    }

    companion object {
        const val DEFAULT_MAX_DISPATCHES = 16
        const val DEFAULT_MAX_CONCURRENT_PREFETCH_ACTIVE = 6
        const val DEFAULT_MAX_READY_FOR_GPU_BYTES = 32L * 1024L * 1024L
        const val MIN_WORKER_THREADS = 1
        const val MAX_WORKER_THREADS = 4
        private const val DEFAULT_WORKER_KEEP_ALIVE_SECONDS = 30L
        private const val COMPLETION_LOCK_STRIPES = 16
        private const val DEFAULT_PRIORITY_QUEUE_CAPACITY = 16

        private class PriorityPreparationTask(
            val priorityTier: Int,
            val distanceSq: Float,
            val sequence: Long,
            private val action: () -> Unit,
        ) : Runnable,
            Comparable<PriorityPreparationTask> {
            override fun compareTo(other: PriorityPreparationTask): Int {
                val tierCmp = priorityTier.compareTo(other.priorityTier)
                if (tierCmp != 0) return tierCmp
                val distCmp = distanceSq.compareTo(other.distanceSq)
                if (distCmp != 0) return distCmp
                return sequence.compareTo(other.sequence)
            }

            override fun run() {
                action()
            }
        }

        private val PRIORITY_TASK_COMPARATOR = Comparator<Runnable> { a, b ->
            when {
                a is PriorityPreparationTask && b is PriorityPreparationTask -> a.compareTo(b)
                a is PriorityPreparationTask -> -1
                b is PriorityPreparationTask -> 1
                else -> 0
            }
        }

        /**
         * Compute bounded background texture preparation worker concurrency for [deviceTier].
         *
         * - [DeviceTier.CONSTRAINED]: 1 thread
         * - [DeviceTier.STANDARD]: `minOf(2, maxOf(1, processors / 2))`
         * - [DeviceTier.HIGH_END]: `(processors / 2).coerceIn(2, 4)`
         */
        internal fun workerCountForDeviceTier(
            deviceTier: DeviceTier,
            availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
        ): Int = SharedFramePacingCoordinator.workerCountForDeviceTier(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )

        internal fun createWorkerExecutor(workerCount: Int): ThreadPoolExecutor {
            val safeWorkers = workerCount.coerceIn(MIN_WORKER_THREADS, MAX_WORKER_THREADS)
            val threadCounter = AtomicInteger(1)
            return ThreadPoolExecutor(
                safeWorkers,
                safeWorkers,
                DEFAULT_WORKER_KEEP_ALIVE_SECONDS,
                TimeUnit.SECONDS,
                PriorityBlockingQueue(DEFAULT_PRIORITY_QUEUE_CAPACITY, PRIORITY_TASK_COMPARATOR),
            ) { runnable ->
                Thread(runnable, "linkpoint-shared-tex-stream-${threadCounter.getAndIncrement()}").apply {
                    isDaemon = true
                }
            }.apply {
                allowCoreThreadTimeOut(true)
            }
        }

        /**
         * Return a metadata-preserving [TextureData] view with empty [TextureData.levels] so
         * unpinned Filament entries do not retain duplicate raw bottom-up pixel arrays once
         * [PreparedFilamentTexture] buffers have been built.
         */
        internal fun stripRawLevels(decoded: TextureData): TextureData = TextureData(
            width = decoded.width,
            height = decoded.height,
            hasAlpha = decoded.hasAlpha,
            levels = emptyList(),
            isFullyTransparent = decoded.isFullyTransparent,
            isPreviewMip = decoded.isPreviewMip,
            targetMaxDimension = decoded.targetMaxDimension,
            pixelFormat = decoded.pixelFormat,
            usage = decoded.usage,
            isTopDown = decoded.isTopDown,
        )

        internal fun capForTexturePoolBytes(maxTexturePoolBytes: Long): Long = minOf(
            DEFAULT_MAX_READY_FOR_GPU_BYTES,
            (maxTexturePoolBytes / 2L).coerceAtLeast(SharedRenderResourcePool.MIN_POOL_BYTES),
        )

        /**
         * Prepare top-down Filament upload buffers on [workerExecutor] from a bottom-up decoded
         * [TextureData] without mutating [decoded].
         *
         * - Uncompressed [TextureUsage.SRGB_COLOR] textures that resolve to linear `RGB565` or
         *   fallback `RGBA8` (when `supportsSrgb8A8 == false`) build a full top-down sRGB-correct
         *   CPU mip chain down to 1x1.
         * - Uncompressed textures whose GPU mipmaps remain valid (hardware `SRGB8_A8` or
         *   [TextureUsage.LINEAR_DATA]) prepare only a top-down level-0 buffer.
         * - Compressed textures, `RG8`, tangent-space normal maps, and already-top-down buffers
         *   return `null`.
         */
        internal fun prepareFilamentTexture(
            decoded: TextureData,
            allowCompactRgb565: Boolean,
            config: FilamentPreparationConfig,
        ): PreparedFilamentTexture? {
            if (!config.enabled) return null
            if (decoded.pixelFormat != TexturePixelFormat.RGBA8 ||
                decoded.pixelFormat.isCompressed ||
                decoded.usage.isTangentNormalMap ||
                decoded.isTopDown ||
                decoded.levels.isEmpty() ||
                decoded.width <= 0 ||
                decoded.height <= 0
            ) {
                return null
            }
            val base = decoded.levels[0]
            if (base.size != decoded.width * decoded.height * 4) return null

            val useRgb565 = config.preferCompactOpaqueRgb565 &&
                config.supportsRgb565 &&
                allowCompactRgb565 &&
                !decoded.hasAlpha &&
                !decoded.isPreviewMip &&
                !decoded.isFullyTransparent &&
                !decoded.usage.isTangentNormalMap
            val format = if (useRgb565) PreparedFilamentPixelFormat.RGB565 else PreparedFilamentPixelFormat.RGBA8
            val isSrgbColor = decoded.usage.isSrgbColor
            val resolvesToLinearFormat = useRgb565 || !config.supportsSrgb8A8
            val needsAlphaCoverageCpuMips = decoded.usage.preservesAlphaCoverage && decoded.hasAlpha && !useRgb565
            val expectedMips = decoded.expectedGpuMipLevels()

            if (isSrgbColor && (resolvesToLinearFormat || needsAlphaCoverageCpuMips) && expectedMips > 1) {
                val mipLevels = TextureOps.buildSrgbMipChain(
                    rgba = base,
                    w = decoded.width,
                    h = decoded.height,
                    flipSourceVertically = true,
                    packRgb565 = useRgb565,
                    preserveAlphaCoverage = decoded.usage.preservesAlphaCoverage,
                )
                if (mipLevels.isEmpty()) return null
                return PreparedFilamentTexture(
                    format = format,
                    levels = mipLevels,
                    isCompactedRgb565 = useRgb565,
                    hasFullMipChain = true,
                    isSrgbMipped = true,
                )
            }

            val level0 = if (useRgb565) {
                TextureOps.flipAndPackRgb565NativeOrder(base, decoded.width, decoded.height)
            } else {
                TextureOps.flipRgbaVertical(base, decoded.width, decoded.height)
            }
            if (level0.isEmpty()) return null
            return PreparedFilamentTexture(
                format = format,
                levels = listOf(level0),
                isCompactedRgb565 = useRgb565,
                hasFullMipChain = expectedMips <= 1,
                isSrgbMipped = isSrgbColor && resolvesToLinearFormat && expectedMips <= 1,
            )
        }

        /**
         * Borrow a direct native-order staging slab from [stagingPool] and populate it with
         * top-row-first RGBA8 level-0 pixels for Filament from a bottom-up decoded [TextureData].
         *
         * Callers MUST return the returned buffer to [stagingPool] inside Filament's
         * `PixelBufferDescriptor` completion callback (never synchronously after `setImage`).
         */
        fun createFilamentTopDownLevel0Buffer(
            d: TextureData,
            stagingPool: NativeBufferPool,
        ): ByteBuffer {
            val base = d.levels[0]
            val buf = stagingPool.acquire(base.size)
            val rowBytes = d.width * 4
            if (!d.isTopDown && d.height > 1 && base.size == rowBytes * d.height) {
                for (y in d.height - 1 downTo 0) {
                    val _ = buf.put(base, y * rowBytes, rowBytes)
                }
            } else {
                val _ = buf.put(base)
            }
            val _ = buf.flip()
            return buf
        }

        /**
         * Borrow a direct native-order staging slab from [stagingPool] and pack RGBA8 level-0
         * pixels into top-row-first native-order 16-bit RGB565 (`Texture.Type.USHORT_565`,
         * 2 bytes/pixel) for Filament, flipping rows only when [d.isTopDown] is false.
         *
         * Callers MUST return the returned buffer to [stagingPool] inside Filament's
         * `PixelBufferDescriptor` completion callback (never synchronously after `setImage`).
         */
        fun createFilamentTopDownRgb565Level0Buffer(
            d: TextureData,
            stagingPool: NativeBufferPool,
        ): ByteBuffer {
            val base = d.levels[0]
            val w = d.width
            val h = d.height
            val outBytes = w * h * 2
            val buf = stagingPool.acquire(outBytes)
            val rowBytes = w * 4
            val rowOrder = if (d.isTopDown) (0 until h) else (h - 1 downTo 0)
            for (y in rowOrder) {
                var s = y * rowBytes
                for (x in 0 until w) {
                    val r = (base[s].toInt() and 0xFF) ushr 3
                    val g = (base[s + 1].toInt() and 0xFF) ushr 2
                    val b = (base[s + 2].toInt() and 0xFF) ushr 3
                    val packed = (r shl 11) or (g shl 5) or b
                    val _ = buf.putShort(packed.toShort())
                    s += 4
                }
            }
            val _ = buf.flip()
            return buf
        }
    }
}
