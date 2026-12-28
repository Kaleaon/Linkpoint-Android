package app.linkpoint.viewer.world

import kotlinx.coroutines.CancellationException

/**
 * Coordinates Filament `SwapChain` creation, bounded-flush teardown, and deferred reclamation
 * so `SurfaceHolder.Callback.surfaceDestroyed` never blocks the Android main thread past the
 * 5-second input ANR threshold when the Filament backend thread is temporarily stalled, while
 * still ensuring the backend destroys the EGL surface before `surfaceDestroyed` returns.
 *
 * In Filament (1.81.1), `Engine.destroySwapChain(sc)` enqueues destruction asynchronously onto
 * the backend command stream rather than executing `eglDestroySurface` synchronously on the
 * calling thread. By probing `Engine.flushAndWait(timeoutNanos)` before `destroySwapChain(sc)`
 * and issuing a second bounded `Engine.flushAndWait(timeoutNanos)` immediately after:
 * - On the normal path, in-flight frames finish within [surfaceDestroyFlushTimeoutNanos],
 *   [destroySwapChain] enqueues teardown, and the post-destroy flush ensures the backend thread
 *   executes `eglDestroySurface` and releases dequeued buffers before `surfaceDestroyed` returns
 *   (worst-case combined wait remains well below Android's 5-second input ANR threshold).
 * - If the backend is stalled beyond [surfaceDestroyFlushTimeoutNanos], [windowSwapChain] is
 *   cleared immediately (so no subsequent `doFrame` can submit work to it) and destruction is
 *   deferred to a lightweight main-thread retry loop until a short probe confirms the backend
 *   has drained. Filament's `createSwapChain(Surface)` retains an `ANativeWindow` reference
 *   until `destroySwapChain` runs, preventing native use-after-free while avoiding an ANR.
 *
 * All methods must be called on the Filament engine thread (the Android main thread).
 */
class SwapChainLifecycleCoordinator<T : Any>(
    private val flushAndWait: (timeoutNanos: Long) -> Boolean,
    private val destroySwapChain: (T) -> Unit,
    private val scheduleDeferredDrain: (delayMs: Long) -> Unit = {},
    private val cancelDeferredDrain: () -> Unit = {},
    private val surfaceDestroyFlushTimeoutNanos: Long = DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
    private val probeFlushTimeoutNanos: Long = DEFAULT_PROBE_FLUSH_TIMEOUT_NS,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    private val onCreateFailure: (Throwable) -> Unit = {},
) {
    var windowSwapChain: T? = null
        private set

    var externalSwapChain: T? = null
        private set

    var headlessSwapChain: T? = null
        private set

    private val pendingDestroy = ArrayDeque<T>()
    private var drainScheduled = false
    private var pendingPostDestroyFlush = false
    private var pendingWindowCreate: (() -> T?)? = null
    private var pendingExternalCreate: (() -> T?)? = null

    val pendingDestroyCount: Int
        get() = pendingDestroy.size

    val hasPendingDestroy: Boolean
        get() = pendingDestroy.isNotEmpty() || pendingPostDestroyFlush

    val hasPendingWindowCreate: Boolean
        get() = pendingWindowCreate != null

    val hasPendingExternalCreate: Boolean
        get() = pendingExternalCreate != null

    /** A resize may update dimensions for an active or genuinely queued external target. */
    internal fun canAcceptExternalViewport(surfaceValid: Boolean, width: Int, height: Int): Boolean = surfaceValid && width > 0 && height > 0 && (externalSwapChain != null || hasPendingExternalCreate)

    val hasAnySwapChain: Boolean
        get() = windowSwapChain != null ||
            externalSwapChain != null ||
            headlessSwapChain != null ||
            pendingDestroy.isNotEmpty() ||
            pendingPostDestroyFlush

    private val needsDrain: Boolean
        get() = pendingDestroy.isNotEmpty() ||
            pendingPostDestroyFlush ||
            pendingWindowCreate != null ||
            pendingExternalCreate != null

    /**
     * Handles `SurfaceHolder.Callback.surfaceCreated`. Retires any active headless (or live
     * window) SwapChain with bounded flush waits, opportunistically drains pending destructions,
     * and creates the new window SwapChain.
     *
     * When replacing an active [windowSwapChain] in place, coalescing onto an already-pending
     * replacement, or when prior teardown is still pending ([hasPendingDestroy]), creation is
     * deferred until prior teardown destroys and flushes on the backend so two producers are never
     * connected to the same live `ANativeWindow`. Returns `null` when creation is deferred or when
     * [createWindowSwapChain] declines creation.
     */
    fun onSurfaceCreated(createWindowSwapChain: () -> T?): T? {
        val _ = retireHeadlessSwapChain()
        val previous = windowSwapChain
        if (previous != null) {
            windowSwapChain = null
            if (pendingDestroy.isNotEmpty() || pendingPostDestroyFlush) {
                val _ = drainPending(surfaceDestroyFlushTimeoutNanos)
            }
            if (!retireSwapChain(previous, surfaceDestroyFlushTimeoutNanos)) {
                pendingWindowCreate = createWindowSwapChain
                scheduleDrainIfNeeded()
                return null
            }
            pendingWindowCreate = null
            return invokeCreateSafely(createWindowSwapChain)?.also { windowSwapChain = it }
        }
        if (pendingWindowCreate != null || hasPendingDestroy) {
            pendingWindowCreate = createWindowSwapChain
            val _ = drainPending(probeFlushTimeoutNanos)
            return windowSwapChain
        }
        return invokeCreateSafely(createWindowSwapChain)?.also { windowSwapChain = it }
    }

    /**
     * Handles `SurfaceHolder.Callback.surfaceDestroyed`.
     *
     * Clears [windowSwapChain] and any queued replacement lambda immediately so no future frame or
     * deferred drain can target the destroyed surface. Returns `true` if the SwapChain was
     * destroyed and flushed synchronously (or none was active), or `false` if destruction or its
     * post-destroy flush was deferred because the backend thread did not drain within
     * [surfaceDestroyFlushTimeoutNanos].
     */
    fun onSurfaceDestroyed(): Boolean {
        pendingWindowCreate = null
        val current = windowSwapChain ?: return true
        windowSwapChain = null
        return retireSwapChain(current, surfaceDestroyFlushTimeoutNanos)
    }

    /**
     * Handles secondary external `Presentation` `SurfaceHolder.Callback.surfaceCreated`.
     * Retires any active headless (or live external) SwapChain with bounded flush waits,
     * opportunistically drains pending destructions, and creates the new [externalSwapChain].
     *
     * When replacing an active [externalSwapChain] in place, coalescing onto an already-pending
     * replacement, or when prior teardown is still pending ([hasPendingDestroy]), creation is
     * deferred until prior teardown destroys and flushes on the backend. Returns `null` when
     * creation is deferred or when [createExternalSwapChain] declines creation.
     */
    fun onExternalSurfaceCreated(createExternalSwapChain: () -> T?): T? {
        val _ = retireHeadlessSwapChain()
        val previous = externalSwapChain
        if (previous != null) {
            externalSwapChain = null
            if (pendingDestroy.isNotEmpty() || pendingPostDestroyFlush) {
                val _ = drainPending(surfaceDestroyFlushTimeoutNanos)
            }
            if (!retireSwapChain(previous, surfaceDestroyFlushTimeoutNanos)) {
                pendingExternalCreate = createExternalSwapChain
                scheduleDrainIfNeeded()
                return null
            }
            pendingExternalCreate = null
            return invokeCreateSafely(createExternalSwapChain)?.also { externalSwapChain = it }
        }
        if (pendingExternalCreate != null || hasPendingDestroy) {
            pendingExternalCreate = createExternalSwapChain
            val _ = drainPending(probeFlushTimeoutNanos)
            return externalSwapChain
        }
        return invokeCreateSafely(createExternalSwapChain)?.also { externalSwapChain = it }
    }

    /**
     * Handles secondary external `Presentation` `SurfaceHolder.Callback.surfaceDestroyed` or
     * external display hot-unplug teardown.
     *
     * Clears [externalSwapChain] and any queued replacement lambda immediately so no future frame
     * or deferred drain can target the destroyed surface. Returns `true` if the SwapChain was
     * destroyed and flushed synchronously (or none was active), or `false` if destruction or its
     * post-destroy flush was deferred because the backend thread did not drain within
     * [surfaceDestroyFlushTimeoutNanos].
     */
    fun onExternalSurfaceDestroyed(): Boolean {
        pendingExternalCreate = null
        val current = externalSwapChain ?: return true
        externalSwapChain = null
        return retireSwapChain(current, surfaceDestroyFlushTimeoutNanos)
    }

    /**
     * Lazily ensures a 1x1 headless SwapChain for background warmup when no window or external
     * SwapChain is attached or awaiting deferred replacement. Returns `null` if a window or
     * external SwapChain is active/pending or creation fails.
     */
    fun ensureHeadlessSwapChain(createHeadlessSwapChain: () -> T?): T? {
        if (windowSwapChain != null ||
            externalSwapChain != null ||
            pendingWindowCreate != null ||
            pendingExternalCreate != null
        ) {
            return null
        }
        headlessSwapChain?.let { return it }
        return createHeadlessSwapChain().also { headlessSwapChain = it }
    }

    /**
     * Retires the headless SwapChain (if any) using a short bounded flush so toggling background
     * warmup or returning to the 3D surface never stalls the UI thread.
     */
    fun retireHeadlessSwapChain(): Boolean {
        val current = headlessSwapChain ?: return true
        headlessSwapChain = null
        return retireSwapChain(current, probeFlushTimeoutNanos)
    }

    /**
     * Attempts to reclaim any deferred SwapChains in FIFO order, finish any pending post-destroy
     * flush, and run queued replacement creations once prior teardown has fully drained.
     * Returns the number of SwapChains destroyed on this call.
     */
    fun drainPending(timeoutNanos: Long = probeFlushTimeoutNanos): Int {
        drainScheduled = false
        if (!needsDrain) {
            cancelDeferredDrain()
            return 0
        }
        var destroyedCount = 0
        if (pendingDestroy.isNotEmpty()) {
            if (!flushAndWait(timeoutNanos)) {
                scheduleDrainIfNeeded()
                return 0
            }
            while (pendingDestroy.isNotEmpty()) {
                val stale = pendingDestroy.removeFirst()
                destroySwapChain(stale)
                destroyedCount++
            }
            pendingPostDestroyFlush = true
        }
        if (pendingPostDestroyFlush) {
            if (!flushAndWait(timeoutNanos)) {
                scheduleDrainIfNeeded()
                return destroyedCount
            }
            pendingPostDestroyFlush = false
        }
        completePendingCreations()
        cancelDeferredDrain()
        return destroyedCount
    }

    /**
     * Final teardown called from a Filament renderer's `destroy()` (`WorldRenderer`,
     * `PlanetRenderer`, `OfflineDressingRoomRenderer`) after a bounded
     * `engine.flushAndWait(timeoutNanos)`. Destroys all active and deferred SwapChains
     * synchronously before `engine.destroy()`.
     */
    fun destroyAll() {
        cancelDeferredDrain()
        drainScheduled = false
        pendingWindowCreate = null
        pendingExternalCreate = null
        pendingPostDestroyFlush = false
        headlessSwapChain?.let { destroySwapChain(it) }
        headlessSwapChain = null
        externalSwapChain?.let { destroySwapChain(it) }
        externalSwapChain = null
        windowSwapChain?.let { destroySwapChain(it) }
        windowSwapChain = null
        while (pendingDestroy.isNotEmpty()) {
            destroySwapChain(pendingDestroy.removeFirst())
        }
    }

    /**
     * Emergency teardown called from a Filament renderer's `destroy()` (`WorldRenderer`,
     * `PlanetRenderer`, `OfflineDressingRoomRenderer`) when `engine.flushAndWait` timed out because
     * Filament's backend thread is wedged. Cancels deferred drains and clears all SwapChain
     * references without calling `destroySwapChain`, which would synchronously block the main
     * thread forever in native `Engine.nDestroySwapChain` -> `FSwapChain::terminate()`.
     */
    fun abandonAll() {
        cancelDeferredDrain()
        drainScheduled = false
        pendingWindowCreate = null
        pendingExternalCreate = null
        pendingPostDestroyFlush = false
        headlessSwapChain = null
        externalSwapChain = null
        windowSwapChain = null
        pendingDestroy.clear()
    }

    private fun completePendingCreations() {
        val windowCreate = pendingWindowCreate
        if (windowCreate != null) {
            pendingWindowCreate = null
            if (windowSwapChain == null) {
                windowSwapChain = invokeCreateSafely(windowCreate)
            }
        }
        val externalCreate = pendingExternalCreate
        if (externalCreate != null) {
            pendingExternalCreate = null
            if (externalSwapChain == null) {
                externalSwapChain = invokeCreateSafely(externalCreate)
            }
        }
    }

    private fun invokeCreateSafely(create: () -> T?): T? = try {
        create()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        onCreateFailure(t)
        null
    }

    private fun retireSwapChain(sc: T, flushTimeoutNanos: Long): Boolean {
        if (pendingDestroy.isEmpty() && !pendingPostDestroyFlush && flushAndWait(flushTimeoutNanos)) {
            destroySwapChain(sc)
            if (flushAndWait(flushTimeoutNanos)) {
                return true
            }
            pendingPostDestroyFlush = true
            scheduleDrainIfNeeded()
            return false
        }
        pendingDestroy.addLast(sc)
        scheduleDrainIfNeeded()
        return false
    }

    private fun scheduleDrainIfNeeded() {
        if (!drainScheduled && needsDrain) {
            drainScheduled = true
            scheduleDeferredDrain(retryDelayMs)
        }
    }

    companion object {
        /**
         * Bounded flush budget during `surfaceDestroyed`: generous enough for normal/heavy frames
         * to finish synchronously while staying well below Android's 5.0 s input ANR threshold.
         */
        const val DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS: Long = 1_200_000_000L

        /** Short probe timeout used when retiring headless SwapChains or draining deferred queues. */
        const val DEFAULT_PROBE_FLUSH_TIMEOUT_NS: Long = 2_000_000L

        /** Retry cadence on the main Handler while waiting for a stalled backend thread to drain. */
        const val DEFAULT_RETRY_DELAY_MS: Long = 50L
    }
}

/**
 * Tracks the single Filament `SwapChain` that currently holds the one-shot first-frame completion
 * callback so teardown paths clear the callback strictly before `Engine.destroySwapChain` runs and
 * only when the SwapChain being destroyed matches the registered one.
 */
internal class FirstFrameSwapChainCallbackTracker<T : Any>(
    private val attachCallback: (T) -> Unit,
    private val detachCallback: (T) -> Unit,
    private val cancelPendingRunnable: () -> Unit = {},
) {
    var activeSwapChain: T? = null
        private set

    fun attachIfNeeded(swapChain: T) {
        if (activeSwapChain === swapChain) return
        clear()
        attachCallback(swapChain)
        activeSwapChain = swapChain
    }

    fun clear() {
        cancelPendingRunnable()
        activeSwapChain?.let(detachCallback)
        activeSwapChain = null
    }

    fun clearIfMatches(swapChain: T): Boolean {
        if (activeSwapChain !== swapChain) return false
        clear()
        return true
    }
}

/**
 * Execute a bounded Filament `engine.flushAndWait(timeoutNanos)` on the main thread, invoking
 * [onTimeout] if the backend fails to drain within [timeoutNanos].
 */
inline fun flushFilamentEngineBounded(
    timeoutNanos: Long,
    flushAndWait: (Long) -> Boolean,
    onTimeout: (Long) -> Unit,
): Boolean {
    val flushed = flushAndWait(timeoutNanos)
    if (!flushed) {
        onTimeout(timeoutNanos)
    }
    return flushed
}

/**
 * Pure-Kotlin teardown coordinator for the synchronous end of a Filament renderer's `destroy()`.
 *
 * When [initialBackendFlushed] is true, runs the full synchronous Filament teardown
 * (`flushAllTextures` -> `destroyAllSwapChains` -> bounded post-swapchain flush ->
 * `releaseScratchBuffers` -> `destroyEngineAndCoreHandles`). When [initialBackendFlushed] is false
 * (or the post-swapchain flush times out), abandons SwapChains without calling native
 * `Engine.destroySwapChain` (`Engine.nDestroySwapChain`) and skips `engine.destroy()` (which blocks
 * forever in `mDriverThread.join()`), preventing a permanent Android main-thread wedge while still
 * releasing CPU scratch buffers.
 */
inline fun finishFilamentEngineDestroyBounded(
    initialBackendFlushed: Boolean,
    hasAnySwapChain: Boolean,
    flushAllTextures: () -> Unit,
    destroyAllSwapChains: () -> Unit,
    abandonAllSwapChains: () -> Unit,
    flushAfterSwapChainDestroy: () -> Boolean,
    releaseScratchBuffers: () -> Unit,
    destroyEngineAndCoreHandles: () -> Unit,
    onAbandonStalledBackend: (stage: String) -> Unit,
): Boolean {
    if (!initialBackendFlushed) {
        abandonAllSwapChains()
        releaseScratchBuffers()
        onAbandonStalledBackend("initial-flush-timeout")
        return false
    }
    flushAllTextures()
    destroyAllSwapChains()
    val postSwapChainFlushed = if (hasAnySwapChain) flushAfterSwapChainDestroy() else true
    releaseScratchBuffers()
    if (!postSwapChainFlushed) {
        onAbandonStalledBackend("swapchain-flush-timeout")
        return false
    }
    destroyEngineAndCoreHandles()
    return true
}

/**
 * Shared bounded teardown coordinator for all Filament renderers (`WorldRenderer`,
 * `PlanetRenderer`, `OfflineDressingRoomRenderer`).
 *
 * Enforces one bounded-wait contract on the Android main thread:
 * 1. Probes the backend with [flushFilamentEngineBounded] using [timeoutNanos] (default 1.2 s).
 * 2. If the initial flush times out, runs [abandonResourcesCpuOnly] and abandons SwapChains via
 *    [finishFilamentEngineDestroyBounded], skipping all native `Engine.destroy*` and
 *    `Engine.destroy()` calls and reporting `"initial-flush-timeout"` to [onAbandonStalledBackend].
 * 3. If the initial flush succeeds, runs [destroySceneResources]. If [destroySceneResources] returns
 *    `false` (indicating a mid-teardown flush timeout such as video recorder SwapChain teardown),
 *    runs [abandonResourcesCpuOnly], [abandonAllSwapChains], [releaseScratchBuffers], and
 *    [onAbandonStalledBackend] with `"scene-teardown-flush-timeout"`, skipping `flushAllTextures`,
 *    `destroyAllSwapChains`, `flushAfterSwapChainDestroy`, and `destroyEngineAndCoreHandles`.
 * 4. Otherwise finishes teardown through [finishFilamentEngineDestroyBounded], running a bounded
 *    post-swapchain flush when [hasAnySwapChain] is true and reporting `"swapchain-flush-timeout"`
 *    (without calling [destroyEngineAndCoreHandles]) if that flush times out.
 *
 * Returns `true` if full synchronous native teardown completed, or `false` if teardown was
 * abandoned to avoid a main-thread ANR.
 */
inline fun destroyFilamentRendererBounded(
    timeoutNanos: Long = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
    flushAndWait: (Long) -> Boolean,
    hasAnySwapChain: () -> Boolean,
    onInitialFlushTimeout: (Long) -> Unit,
    onPostSwapChainFlushTimeout: (Long) -> Unit,
    destroySceneResources: () -> Boolean,
    abandonResourcesCpuOnly: () -> Unit,
    flushAllTextures: () -> Unit = {},
    destroyAllSwapChains: () -> Unit,
    abandonAllSwapChains: () -> Unit,
    releaseScratchBuffers: () -> Unit = {},
    destroyEngineAndCoreHandles: () -> Unit,
    onAbandonStalledBackend: (stage: String) -> Unit,
): Boolean {
    val initialBackendFlushed = flushFilamentEngineBounded(
        timeoutNanos = timeoutNanos,
        flushAndWait = flushAndWait,
        onTimeout = onInitialFlushTimeout,
    )
    if (!initialBackendFlushed) {
        abandonResourcesCpuOnly()
        return finishFilamentEngineDestroyBounded(
            initialBackendFlushed = false,
            hasAnySwapChain = hasAnySwapChain(),
            flushAllTextures = {},
            destroyAllSwapChains = {},
            abandonAllSwapChains = abandonAllSwapChains,
            flushAfterSwapChainDestroy = { false },
            releaseScratchBuffers = releaseScratchBuffers,
            destroyEngineAndCoreHandles = {},
            onAbandonStalledBackend = onAbandonStalledBackend,
        )
    }
    if (!destroySceneResources()) {
        abandonResourcesCpuOnly()
        abandonAllSwapChains()
        releaseScratchBuffers()
        onAbandonStalledBackend("scene-teardown-flush-timeout")
        return false
    }
    return finishFilamentEngineDestroyBounded(
        initialBackendFlushed = true,
        hasAnySwapChain = hasAnySwapChain(),
        flushAllTextures = flushAllTextures,
        destroyAllSwapChains = destroyAllSwapChains,
        abandonAllSwapChains = abandonAllSwapChains,
        flushAfterSwapChainDestroy = {
            flushFilamentEngineBounded(
                timeoutNanos = timeoutNanos,
                flushAndWait = flushAndWait,
                onTimeout = onPostSwapChainFlushTimeout,
            )
        },
        releaseScratchBuffers = releaseScratchBuffers,
        destroyEngineAndCoreHandles = destroyEngineAndCoreHandles,
        onAbandonStalledBackend = onAbandonStalledBackend,
    )
}

/**
 * Pure-Kotlin policy deciding whether `surfaceCreated` should defer `Engine.createSwapChain`
 * until `surfaceChanged` confirms dimensions are within `SOFTWARE_GL_MAX_SURFACE_DIMENSION`.
 *
 * On software OpenGL ES renderers (`postProcessingSupported == false`), deferring creation ensures
 * `SurfaceHolder.setFixedSize` always runs before Filament's backend thread binds an `EGLSurface`
 * to the `ANativeWindow`. Real GPUs and Vulkan (`postProcessingSupported == true`) keep eager
 * `SwapChain` creation in `surfaceCreated`.
 */
internal fun shouldDeferSwapChainCreationUntilSurfaceChanged(
    postProcessingSupported: Boolean,
): Boolean = !postProcessingSupported

/**
 * Computes the capped `(width, height)` for `SurfaceHolder.setFixedSize` on software OpenGL ES
 * renderers when `maxOf(width, height) > maxDimension`, or returns `null` when the surface should
 * keep its native dimensions (hardware GPU/Vulkan or already within [maxDimension]).
 */
internal fun resolveSoftwareGlFixedSurfaceSize(
    width: Int,
    height: Int,
    postProcessingSupported: Boolean,
    maxDimension: Int,
): Pair<Int, Int>? {
    if (postProcessingSupported || width <= 0 || height <= 0 || maxDimension <= 0) return null
    val longEdge = maxOf(width, height)
    if (longEdge <= maxDimension) return null
    val scale = maxDimension.toFloat() / longEdge
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

/**
 * Pure-Kotlin policy deciding whether to attach Filament's native
 * `SwapChain.setFrameCompletedCallback` (`EGLSyncKHR`/`GLSync` fence wait) for the one-shot
 * first-frame signal. Software OpenGL ES renderers (`postProcessingSupported == false`) instead
 * dispatch the one-shot signal on the main Handler after `renderer.endFrame()` returns.
 */
internal fun shouldUseNativeFirstFrameCallback(
    postProcessingSupported: Boolean,
): Boolean = postProcessingSupported

/**
 * Executes a blocking teardown/close [action] on a daemon thread and waits at most [timeoutMs] ms
 * for completion, returning `true` if [action] finished within the budget or `false` if it timed
 * out (invoking [onTimeout]). Used by instrumentation teardown to prevent an abandoned Filament
 * SwapChain from wedging `ActivityScenario.close()` indefinitely after `PAUSED`.
 */
fun runBoundedCloseAction(
    timeoutMs: Long,
    threadName: String = "bounded-close",
    action: () -> Unit,
    onError: (Throwable) -> Unit = {},
    onTimeout: () -> Unit = {},
): Boolean {
    val latch = java.util.concurrent.CountDownLatch(1)
    val worker = Thread(
        {
            try {
                action()
            } catch (t: Throwable) {
                onError(t)
            } finally {
                latch.countDown()
            }
        },
        threadName,
    ).apply {
        isDaemon = true
    }
    worker.start()
    val completed = try {
        latch.await(timeoutMs.coerceAtLeast(1L), java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    if (!completed) {
        onTimeout()
    }
    return completed
}

/**
 * Guards native Filament `Engine.createSwapChain(surface)` creation on the Android main thread.
 *
 * Returns `null` when the renderer is already destroyed, the target `Surface` is no longer valid,
 * or native SwapChain creation throws — invoking [onFailure] instead of crashing the UI thread.
 */
internal inline fun <T : Any> createSwapChainGuarded(
    isDestroyed: Boolean,
    isSurfaceValid: Boolean,
    create: () -> T,
    onFailure: (Throwable) -> Unit,
): T? {
    if (isDestroyed || !isSurfaceValid) return null
    return try {
        create()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        onFailure(t)
        null
    }
}
