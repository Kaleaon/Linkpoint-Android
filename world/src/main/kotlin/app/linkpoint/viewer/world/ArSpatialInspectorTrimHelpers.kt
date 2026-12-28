package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the stopped-handler handoff for a coalesced GPU flush. An active frame normally
 * consumes the signal; entering pause cancels that frame and transfers its pending work.
 * Repeated paused updates must not revive exhausted retry budgets or enqueue duplicates.
 */
internal class ArInspectorStoppedGpuCacheFlushDispatch(
    private val pending: PendingGpuCacheFlushSignal,
    private val hasActiveFrame: () -> Boolean,
    private val isDestroyed: () -> Boolean,
) {
    private val scheduled = AtomicBoolean(false)

    fun onPause(wasPaused: Boolean, post: (Long) -> Boolean) {
        if (!wasPaused) schedule(delayMs = 0L, post = post)
    }

    fun schedule(delayMs: Long, post: (Long) -> Boolean) {
        if (!pending.isPending || hasActiveFrame() || isDestroyed()) return
        if (scheduled.compareAndSet(false, true) && !post(delayMs)) {
            scheduled.set(false)
        }
    }

    fun beginDrain(): Boolean {
        scheduled.set(false)
        return pending.isPending && !hasActiveFrame() && !isDestroyed()
    }

    fun cancel() {
        scheduled.set(false)
    }
}

/**
 * Bounded delayed retry budget for a stopped AR inspector's GPU flush. A timeout
 * leaves the coalesced flush pending; do not spin or schedule after destruction.
 */
internal class ArInspectorStoppedGpuCacheFlushRetries {
    private val lock = Any()
    private var attempts = 0

    fun reset() {
        synchronized(lock) { attempts = 0 }
    }

    fun scheduleAfterTimeout(
        fromStoppedHandler: Boolean,
        hasActiveFrame: Boolean,
        destroyed: Boolean,
        schedule: (Long) -> Unit,
    ) {
        if (!fromStoppedHandler || hasActiveFrame || destroyed) return
        val delayMs = synchronized(lock) {
            if (attempts >= RenderThreadTrimDispatcher.DEFAULT_MAX_RETRY_ATTEMPTS) return
            val delay = (RenderThreadTrimDispatcher.DEFAULT_INITIAL_RETRY_DELAY_MS shl attempts)
                .coerceAtMost(RenderThreadTrimDispatcher.MAX_RETRY_DELAY_MS)
            attempts++
            delay
        }
        schedule(delayMs)
    }
}

internal fun <T : Any> executeArSpatialInspectorTrim(
    tier: MemoryTrimTier,
    fromStoppedHandler: Boolean,
    hasVisibleActiveSurface: Boolean,
    trimCoordinator: BuildStudioTrimCoordinator<T>,
    textureBudgetController: BuildStudioTextureBudgetController<T>,
    textureLoadQueue: BuildStudioTextureLoadQueue,
    trimDispatcher: RenderThreadTrimDispatcher,
    cancelTextureLoad: () -> Unit,
    clearSubjectGeometry: () -> Unit,
    flushAndWait: () -> Boolean,
    onBeforeDestroyTexture: (T) -> Unit,
    destroyTexture: (T) -> Unit,
    trimMaterials: (aggressive: Boolean) -> Unit,
    reclaimRetiredMaterials: () -> Unit,
    clearStagingPool: () -> Unit,
    releaseScratchBuffers: () -> Unit,
    onAggressiveTrimCompleted: () -> Unit,
    markSceneGeometryDirty: () -> Unit,
    requestActiveFrame: () -> Unit,
): BuildStudioTrimResult {
    val result = trimCoordinator.executeNormalTrim(
        cancelTextureLoad = cancelTextureLoad,
        clearPrimScene = clearSubjectGeometry,
        flushAndWait = flushAndWait,
        onBeforeDestroyTexture = onBeforeDestroyTexture,
        destroyTexture = destroyTexture,
        trimMaterials = { trimMaterials(tier.isAggressive) },
        reclaimRetiredMaterials = reclaimRetiredMaterials,
        clearStagingPool = clearStagingPool,
        clearSessionCaches = {},
        releaseScratchBuffers = releaseScratchBuffers,
        markSceneGeometryDirty = markSceneGeometryDirty,
        requestActiveFrameIfVisible = {
            if (!fromStoppedHandler && hasVisibleActiveSurface) {
                requestActiveFrame()
            }
        },
    )
    if (result.completed && tier.isAggressive) {
        onAggressiveTrimCompleted()
    }
    textureLoadQueue.retainAttempted(textureBudgetController.attemptedTextureIds)
    if (!result.completed) {
        val _ = trimDispatcher.scheduleRetry(tier)
    } else {
        trimDispatcher.resetRetries()
    }
    return result
}

/**
 * Pure-Kotlin coordinator for [ArSpatialInspectorRenderer.destroy], integrating ARCore stream
 * teardown with [destroyFilamentRendererBounded] so:
 * - On a healthy Filament backend, [destroyArCoreSceneLayer] destroys and flushes the Filament
 *   camera stream before [releaseArCoreBridge] tears down `ArCoreEglFrameBridge`.
 * - On a wedged Filament backend (initial flush timeout), [destroyArCoreSceneLayer] is skipped to
 *   avoid an unbounded or extra stall on native Filament calls; [abandonArCoreSceneLayerCpuOnly]
 *   clears Kotlin references and [releaseArCoreBridge] releases the bridge with deferred
 *   `ImageReader` closure.
 * - If [destroyArCoreSceneLayer] returns `false` (stream flush timed out), [releaseArCoreBridge]
 *   still runs and native engine teardown is abandoned safely.
 */
internal inline fun destroyArSpatialInspectorRendererBounded(
    timeoutNanos: Long = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
    flushAndWait: (Long) -> Boolean,
    hasAnySwapChain: () -> Boolean,
    onInitialFlushTimeout: (Long) -> Unit,
    onPostSwapChainFlushTimeout: (Long) -> Unit,
    destroyArCoreSceneLayer: () -> Boolean,
    releaseArCoreBridge: () -> Unit,
    abandonArCoreSceneLayerCpuOnly: () -> Unit,
    destroyRemainingSceneResources: () -> Boolean,
    abandonRemainingResourcesCpuOnly: () -> Unit,
    destroyAllSwapChains: () -> Unit,
    abandonAllSwapChains: () -> Unit,
    releaseScratchBuffers: () -> Unit = {},
    destroyEngineAndCoreHandles: () -> Unit,
    onAbandonStalledBackend: (stage: String) -> Unit,
): Boolean = destroyFilamentRendererBounded(
    timeoutNanos = timeoutNanos,
    flushAndWait = flushAndWait,
    hasAnySwapChain = hasAnySwapChain,
    onInitialFlushTimeout = onInitialFlushTimeout,
    onPostSwapChainFlushTimeout = onPostSwapChainFlushTimeout,
    destroySceneResources = {
        val streamFlushed = destroyArCoreSceneLayer()
        releaseArCoreBridge()
        if (!streamFlushed) {
            return@destroyFilamentRendererBounded false
        }
        destroyRemainingSceneResources()
    },
    abandonResourcesCpuOnly = {
        abandonArCoreSceneLayerCpuOnly()
        releaseArCoreBridge()
        abandonRemainingResourcesCpuOnly()
    },
    destroyAllSwapChains = destroyAllSwapChains,
    abandonAllSwapChains = abandonAllSwapChains,
    releaseScratchBuffers = releaseScratchBuffers,
    destroyEngineAndCoreHandles = destroyEngineAndCoreHandles,
    onAbandonStalledBackend = onAbandonStalledBackend,
)
