package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.ThermalHeadroomTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Thread-safe, dynamically resizable coroutine permit limiter shared across background CPU
 * texture split-pack caches ([SplitSpecularPackCache] and [SplitTransmissionThicknessPackCache])
 * so combined concurrent packing jobs never exceed [SharedFramePacingCoordinator.resolveMaxBackgroundWorkers].
 */
class SplitPackWorkerPermitLimiter(
    initialMaxConcurrentWorkers: Int = SharedTextureStreamer.workerCountForDeviceTier(DeviceTier.STANDARD),
) {
    private val lock = Any()
    private val pendingWaiters = ArrayDeque<CompletableDeferred<Unit>>()
    private var activeWorkers: Int = 0

    @Volatile var maxConcurrentWorkers: Int = initialMaxConcurrentWorkers.coerceAtLeast(1)
        private set

    val activeWorkerCount: Int
        get() = synchronized(lock) { activeWorkers }

    internal val pendingWaiterCount: Int
        get() = synchronized(lock) { pendingWaiters.size }

    internal var onStateChanged: (() -> Unit)? = null

    /**
     * Adjusts the maximum concurrent packing jobs directly to [maxWorkers] (clamped to at least 1).
     * In-flight jobs finish cleanly; pending waiters are woken when the limit increases.
     */
    fun updateMaxConcurrentWorkers(maxWorkers: Int) {
        val nextLimit = maxWorkers.coerceAtLeast(1)
        val toWake = ArrayList<CompletableDeferred<Unit>>()
        synchronized(lock) {
            maxConcurrentWorkers = nextLimit
            while (activeWorkers < maxConcurrentWorkers && pendingWaiters.isNotEmpty()) {
                activeWorkers++
                val _ = toWake.add(pendingWaiters.removeFirst())
            }
        }
        for (waiter in toWake) {
            val _ = waiter.complete(Unit)
        }
        onStateChanged?.invoke()
    }

    /** Adjusts the maximum concurrent packing jobs for [deviceTier] (1 worker on [DeviceTier.CONSTRAINED]). */
    fun updateConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        updateMaxConcurrentWorkers(
            SharedFramePacingCoordinator.workerCountForDeviceTier(
                deviceTier = deviceTier,
                availableProcessors = availableProcessors,
            ),
        )
    }

    /**
     * Adjusts the maximum concurrent packing jobs from [deviceTier], [thermalTier], and
     * [effectiveBatterySaver] using the shared [SharedFramePacingCoordinator] policy.
     */
    fun updateConcurrency(
        deviceTier: DeviceTier,
        thermalTier: ThermalHeadroomTier,
        effectiveBatterySaver: Boolean,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        updateMaxConcurrentWorkers(
            SharedFramePacingCoordinator.resolveMaxBackgroundWorkers(
                deviceTier = deviceTier,
                thermalTier = thermalTier,
                effectiveBatterySaver = effectiveBatterySaver,
                availableProcessors = availableProcessors,
            ),
        )
    }

    suspend fun acquire() {
        val waiter: CompletableDeferred<Unit>? = synchronized(lock) {
            if (activeWorkers < maxConcurrentWorkers) {
                activeWorkers++
                null
            } else {
                CompletableDeferred<Unit>().also { pendingWaiters.addLast(it) }
            }
        }
        onStateChanged?.invoke()
        if (waiter != null) {
            try {
                waiter.await()
            } catch (e: CancellationException) {
                val handedOff = synchronized(lock) {
                    !pendingWaiters.remove(waiter)
                }
                if (handedOff) {
                    release()
                } else {
                    onStateChanged?.invoke()
                }
                throw e
            }
        }
    }

    fun release() {
        val nextToWake: CompletableDeferred<Unit>? = synchronized(lock) {
            if (activeWorkers <= maxConcurrentWorkers && pendingWaiters.isNotEmpty()) {
                pendingWaiters.removeFirst()
            } else {
                activeWorkers = (activeWorkers - 1).coerceAtLeast(0)
                null
            }
        }
        val _ = nextToWake?.complete(Unit)
        onStateChanged?.invoke()
    }
}
