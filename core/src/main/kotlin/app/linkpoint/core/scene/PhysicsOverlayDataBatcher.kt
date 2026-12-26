package app.linkpoint.core.scene

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Batches and throttles `GetObjectPhysicsData` capability requests for visible in-world objects
 * while the Physics Shapes overlay is active.
 *
 * - Issues zero requests while [enabled] is `false`.
 * - Caps batch size to [maxBatchSize] UUIDs, concurrent batches to [maxInFlightBatches], and
 *   dispatch cadence to [minBatchIntervalMs].
 * - Cancels in-flight batch requests and clears pending queues immediately when disabled.
 */
class PhysicsOverlayDataBatcher(
    private val scope: CoroutineScope,
    private val fetchBatch: suspend (List<UUID>) -> Map<UUID, ObjectPhysicsData>,
    private val maxBatchSize: Int = DEFAULT_MAX_BATCH_SIZE,
    private val minBatchIntervalMs: Long = DEFAULT_MIN_BATCH_INTERVAL_MS,
    private val maxInFlightBatches: Int = DEFAULT_MAX_IN_FLIGHT_BATCHES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var enabled: Boolean = false

    private val lock = Any()
    private val pendingQueue = LinkedHashSet<UUID>()
    private val inFlightIds = HashSet<UUID>()
    private val attemptedIds = LinkedHashSet<UUID>()
    private val activeJobs = ConcurrentHashMap.newKeySet<Job>()
    private val inFlightBatches = AtomicInteger(0)
    private var lastDispatchMs: Long = 0L

    val isEnabled: Boolean
        get() = enabled

    fun setEnabled(active: Boolean) {
        if (enabled == active) return
        enabled = active
        if (!active) {
            cancelAll()
        }
    }

    /**
     * Enqueue object UUIDs that currently lack cached [ObjectPhysicsData] and dispatch at most one
     * throttled batch when [enabled] is `true`.
     */
    fun enqueueAndMaybeDispatch(missingObjectIds: Collection<UUID>) {
        if (!enabled || missingObjectIds.isEmpty()) return
        val batchToSend: List<UUID>? = synchronized(lock) {
            if (!enabled) return
            for (id in missingObjectIds) {
                if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) continue
                if (id in inFlightIds || id in attemptedIds) continue
                if (pendingQueue.size >= MAX_PENDING_IDS) break
                val _ = pendingQueue.add(id)
            }
            if (pendingQueue.isEmpty()) return
            if (inFlightBatches.get() >= maxInFlightBatches) return
            val now = clock()
            if (lastDispatchMs > 0L && now - lastDispatchMs < minBatchIntervalMs) return

            val takeCount = minOf(pendingQueue.size, maxBatchSize.coerceAtLeast(1))
            val batch = ArrayList<UUID>(takeCount)
            val it = pendingQueue.iterator()
            while (it.hasNext() && batch.size < takeCount) {
                val id = it.next()
                it.remove()
                batch.add(id)
                val _ = inFlightIds.add(id)
            }
            if (batch.isEmpty()) {
                null
            } else {
                lastDispatchMs = now
                val _ = inFlightBatches.incrementAndGet()
                batch
            }
        }

        if (batchToSend == null) return
        lateinit var job: Job
        job = scope.launch {
            try {
                if (!enabled) return@launch
                val _ = fetchBatch(batchToSend)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort diagnostic overlay; never crash render/session loop.
            } finally {
                val _ = inFlightBatches.decrementAndGet()
                synchronized(lock) {
                    for (id in batchToSend) {
                        val _ = inFlightIds.remove(id)
                        if (enabled) {
                            val _ = attemptedIds.add(id)
                        }
                    }
                    if (attemptedIds.size > MAX_ATTEMPTED_IDS) {
                        val overflow = attemptedIds.size - MAX_ATTEMPTED_IDS
                        val it = attemptedIds.iterator()
                        var removed = 0
                        while (it.hasNext() && removed < overflow) {
                            val _ = it.next()
                            it.remove()
                            removed++
                        }
                    }
                }
                val _ = activeJobs.remove(job)
            }
        }
        val _ = activeJobs.add(job)
    }

    /** Cancels all in-flight batch requests and clears pending/attempted tracking. */
    fun cancelAll() {
        synchronized(lock) {
            pendingQueue.clear()
            inFlightIds.clear()
            attemptedIds.clear()
            lastDispatchMs = 0L
        }
        val jobs = ArrayList(activeJobs)
        activeJobs.clear()
        for (j in jobs) {
            if (j.isActive) j.cancel()
        }
    }

    companion object {
        const val DEFAULT_MAX_BATCH_SIZE: Int = 32
        const val DEFAULT_MIN_BATCH_INTERVAL_MS: Long = 250L
        const val DEFAULT_MAX_IN_FLIGHT_BATCHES: Int = 2
        private const val MAX_PENDING_IDS: Int = 256
        private const val MAX_ATTEMPTED_IDS: Int = 1024
    }
}
