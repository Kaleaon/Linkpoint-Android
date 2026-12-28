package app.linkpoint.core.net

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Mutable, thread-safe priority handle that can be shared across queued gate acquisitions and
 * promoted or reprioritized dynamically without blocking callers.
 */
internal class PriorityToken<P : Comparable<P>>(
    initialPriority: P,
) {
    internal fun interface Listener<P : Comparable<P>> {
        fun onPriorityChanged(newPriority: P)
    }

    private val priorityRef = AtomicReference(initialPriority)
    private val listenerLock = Any()
    private val listeners = ArrayList<Listener<P>>(2)

    val priority: P
        get() = priorityRef.get()

    /**
     * Unconditionally updates this token's priority to [newPriority] and notifies any active gate
     * waiters. Returns `true` if the priority changed.
     */
    fun updatePriority(newPriority: P): Boolean {
        val prev = priorityRef.getAndSet(newPriority)
        if (prev == newPriority) return false
        notifyListeners(newPriority)
        return true
    }

    /**
     * Promotes this token to [candidate] only when [candidate] has higher urgency (`candidate < current`).
     * Returns `true` if the priority improved.
     */
    fun promote(candidate: P): Boolean {
        while (true) {
            val current = priorityRef.get()
            if (candidate >= current) return false
            if (priorityRef.compareAndSet(current, candidate)) {
                notifyListeners(candidate)
                return true
            }
        }
    }

    internal fun attach(listener: Listener<P>) {
        synchronized(listenerLock) {
            listeners += listener
        }
    }

    internal fun detach(listener: Listener<P>) {
        synchronized(listenerLock) {
            val _ = listeners.remove(listener)
        }
    }

    private fun notifyListeners(newPriority: P) {
        val snapshot = synchronized(listenerLock) {
            if (listeners.isEmpty()) return
            ArrayList(listeners)
        }
        for (i in snapshot.indices) {
            snapshot[i].onPriorityChanged(newPriority)
        }
    }
}

/**
 * Thread-safe, coroutine-friendly concurrency gate that wakes waiting coroutines in priority order
 * (ascending [Comparable] order, FIFO tie-breaking for equal priorities).
 *
 * Key properties:
 * - Supports runtime ceiling updates via [updateLimit] without cancelling active holders.
 * - Supports dynamic reprioritization of waiting [PriorityToken] instances.
 * - Optionally reserves [initialReservedHighPriorityPermits] permits for high-priority requests
 *   so normal-priority work stays bounded to [maxPermits] while high-priority bursts can use up
 *   to [totalMaxPermits].
 * - Prevents indefinite starvation of lower-priority waiters under continuous high-priority load
 *   via bounded wait-time aging ([starvationAgingWindowMs]) and a consecutive high-priority grant
 *   cap ([maxConsecutiveHighPriorityGrants]).
 * - Removes waiters on coroutine cancellation and guarantees zero permit leaks.
 */
internal class PriorityConcurrencyGate<P : Comparable<P>>(
    initialLimit: Int,
    initialReservedHighPriorityPermits: Int = 0,
    private val isHighPriority: (P) -> Boolean = { true },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val starvationAgingWindowMs: Long = DEFAULT_STARVATION_AGING_WINDOW_MS,
    private val maxConsecutiveHighPriorityGrants: Int = DEFAULT_MAX_CONSECUTIVE_HIGH_PRIORITY_GRANTS,
) {
    /**
     * Token representing an acquired permit; guards against accidental double-release.
     */
    class Permit internal constructor(
        internal val countedAsNormal: Boolean,
    ) {
        private val released = AtomicBoolean(false)

        internal fun markReleased(): Boolean = released.compareAndSet(false, true)
    }

    private class Waiter<P : Comparable<P>>(
        val cont: CancellableContinuation<Permit>,
        var priority: P,
        val sequence: Long,
        val enqueuedAtMs: Long,
        var removed: Boolean = false,
        var token: PriorityToken<P>? = null,
        var listener: PriorityToken.Listener<P>? = null,
    )

    private data class GrantedWaiter<P : Comparable<P>>(
        val waiter: Waiter<P>,
        val permit: Permit,
    )

    private val lock = Any()

    @Volatile
    private var _normalLimit: Int = initialLimit.coerceAtLeast(1)

    @Volatile
    private var _reservedHighPriorityPermits: Int = initialReservedHighPriorityPermits.coerceAtLeast(0)

    private var inUse: Int = 0
    private var normalInUse: Int = 0
    private var nextSequence: Long = 0L
    private var consecutiveHighPriorityGrants: Int = 0
    private val waiters = ArrayList<Waiter<P>>()
    private val _waitingCount = MutableStateFlow(0)

    /** Current normal-priority permit ceiling. */
    val maxPermits: Int
        get() = _normalLimit

    /** Permits reserved for high-priority requests above [maxPermits]. */
    val reservedHighPriorityPermits: Int
        get() = _reservedHighPriorityPermits

    /** Combined permit ceiling (`maxPermits + reservedHighPriorityPermits`). */
    val totalMaxPermits: Int
        get() = _normalLimit + _reservedHighPriorityPermits

    /** Number of permits currently held by active coroutines. */
    val activePermits: Int
        get() = synchronized(lock) { inUse }

    /** Number of coroutines currently waiting for a permit. */
    val waitingCount: Int
        get() = synchronized(lock) { waiters.size }

    /** [waitingCount] as a flow, so tests/diagnostics can await a queued waiter event-driven. */
    val waitingCountFlow: StateFlow<Int> = _waitingCount.asStateFlow()

    /**
     * Update the permit ceiling at runtime. Never cancels or fails active holders; lowering the
     * ceiling constrains subsequent acquisitions while raising it wakes queued waiters in priority
     * order.
     */
    fun updateLimit(
        newLimit: Int,
        newReservedHighPriorityPermits: Int = _reservedHighPriorityPermits,
    ) {
        val clampedNormal = newLimit.coerceAtLeast(1)
        val clampedReserved = newReservedHighPriorityPermits.coerceAtLeast(0)
        val toResume = ArrayList<GrantedWaiter<P>>()
        synchronized(lock) {
            _normalLimit = clampedNormal
            _reservedHighPriorityPermits = clampedReserved
            drainWaitersLocked(toResume)
        }
        resumeAll(toResume)
    }

    suspend fun acquire(priority: P): Permit = acquire(PriorityToken(priority))

    suspend fun acquire(token: PriorityToken<P>): Permit {
        val initialPriority = token.priority
        val immediatePermit = synchronized(lock) {
            if (waiters.isEmpty() && canAcquireImmediatelyLocked(isHighPriority(initialPriority))) {
                grantPermitLocked(isHighPriority(initialPriority))
            } else {
                null
            }
        }
        if (immediatePermit != null) return immediatePermit

        return suspendCancellableCoroutine { cont ->
            var grantedPermit: Permit? = null
            var waiter: Waiter<P>? = null
            val toResume = ArrayList<GrantedWaiter<P>>(1)
            synchronized(lock) {
                val currentPriority = token.priority
                if (waiters.isEmpty() && canAcquireImmediatelyLocked(isHighPriority(currentPriority))) {
                    grantedPermit = grantPermitLocked(isHighPriority(currentPriority))
                } else {
                    val w = Waiter(
                        cont = cont,
                        priority = currentPriority,
                        sequence = nextSequence++,
                        enqueuedAtMs = clockMs(),
                    )
                    waiters += w
                    waiter = w
                    drainWaitersLocked(toResume)
                }
            }
            val immediate = grantedPermit
            if (immediate != null) {
                cont.resume(immediate) { _, _, _ -> release(immediate) }
                return@suspendCancellableCoroutine
            }

            val registered = waiter!!
            if (!registered.removed) {
                val listener = PriorityToken.Listener<P> { updatedPriority ->
                    reprioritizeWaiter(registered, updatedPriority)
                }
                registered.token = token
                registered.listener = listener
                token.attach(listener)

                // Re-check once after attaching in case the token changed between enqueue and attach.
                val latestPriority = token.priority
                if (latestPriority != registered.priority) {
                    reprioritizeWaiter(registered, latestPriority)
                }

                cont.invokeOnCancellation {
                    token.detach(listener)
                    synchronized(lock) {
                        if (!registered.removed) {
                            registered.removed = true
                            val _ = waiters.remove(registered)
                            _waitingCount.value = waiters.size
                        }
                    }
                }
            }
            if (toResume.isNotEmpty()) {
                resumeAll(toResume)
            }
        }
    }

    fun release(permit: Permit) {
        if (!permit.markReleased()) return
        val toResume = ArrayList<GrantedWaiter<P>>()
        synchronized(lock) {
            check(inUse > 0) { "PriorityConcurrencyGate.release() called without an acquired permit" }
            inUse--
            if (permit.countedAsNormal) {
                check(normalInUse > 0) { "PriorityConcurrencyGate.release() normal permit underflow" }
                normalInUse--
            }
            drainWaitersLocked(toResume)
        }
        resumeAll(toResume)
    }

    suspend inline fun <T> withPermit(priority: P, block: () -> T): T {
        val permit = acquire(priority)
        return try {
            block()
        } finally {
            release(permit)
        }
    }

    suspend inline fun <T> withPermit(token: PriorityToken<P>, block: () -> T): T {
        val permit = acquire(token)
        return try {
            block()
        } finally {
            release(permit)
        }
    }

    private fun reprioritizeWaiter(waiter: Waiter<P>, newPriority: P) {
        val toResume = ArrayList<GrantedWaiter<P>>()
        synchronized(lock) {
            if (waiter.removed) return
            waiter.priority = newPriority
            // Promoting a normal waiter to high-priority may make it immediately eligible for a
            // free reserved high-priority permit.
            drainWaitersLocked(toResume)
        }
        resumeAll(toResume)
    }

    private fun canAcquireImmediatelyLocked(highPriority: Boolean): Boolean {
        val totalLimit = _normalLimit + _reservedHighPriorityPermits
        if (inUse >= totalLimit) return false
        return if (highPriority) {
            true
        } else {
            normalInUse < _normalLimit
        }
    }

    private fun grantPermitLocked(highPriority: Boolean): Permit {
        inUse++
        val countedAsNormal = !highPriority
        if (countedAsNormal) {
            normalInUse++
        }
        return Permit(countedAsNormal = countedAsNormal)
    }

    private fun drainWaitersLocked(out: MutableList<GrantedWaiter<P>>) {
        val totalLimit = _normalLimit + _reservedHighPriorityPermits
        val nowMs = clockMs()

        while (inUse < totalLimit && waiters.isNotEmpty()) {
            var bestOverallIdx = -1
            var bestHighIdx = -1
            var bestNormalIdx = -1
            var oldestAgedNormalIdx = -1

            var i = 0
            while (i < waiters.size) {
                val w = waiters[i]
                if (!w.cont.isActive) {
                    w.removed = true
                    waiters.removeAt(i)
                    continue
                }
                if (bestOverallIdx == -1 || isHigherUrgency(w, waiters[bestOverallIdx])) {
                    bestOverallIdx = i
                }
                if (isHighPriority(w.priority)) {
                    if (bestHighIdx == -1 || isHigherUrgency(w, waiters[bestHighIdx])) {
                        bestHighIdx = i
                    }
                } else {
                    if (bestNormalIdx == -1 || isHigherUrgency(w, waiters[bestNormalIdx])) {
                        bestNormalIdx = i
                    }
                    if (starvationAgingWindowMs >= 0L && (nowMs - w.enqueuedAtMs) >= starvationAgingWindowMs) {
                        if (oldestAgedNormalIdx == -1 || isOlderOrMoreUrgent(w, waiters[oldestAgedNormalIdx])) {
                            oldestAgedNormalIdx = i
                        }
                    }
                }
                i++
            }

            if (bestOverallIdx == -1) break

            val canGrantNormal = normalInUse < _normalLimit
            val starvationTriggered = canGrantNormal &&
                bestNormalIdx != -1 &&
                (oldestAgedNormalIdx != -1 || consecutiveHighPriorityGrants >= maxConsecutiveHighPriorityGrants)

            val chosenIdx = when {
                starvationTriggered -> if (oldestAgedNormalIdx != -1) oldestAgedNormalIdx else bestNormalIdx
                canGrantNormal -> bestOverallIdx
                else -> bestHighIdx
            }

            if (chosenIdx == -1) break

            val chosen = waiters.removeAt(chosenIdx)
            chosen.removed = true
            val chosenIsHigh = isHighPriority(chosen.priority)
            val permit = grantPermitLocked(chosenIsHigh)
            if (chosenIsHigh && bestNormalIdx != -1) {
                consecutiveHighPriorityGrants++
            } else {
                consecutiveHighPriorityGrants = 0
            }
            out += GrantedWaiter(chosen, permit)
        }
        _waitingCount.value = waiters.size
    }

    private fun isHigherUrgency(candidate: Waiter<P>, incumbent: Waiter<P>): Boolean {
        val cmp = candidate.priority.compareTo(incumbent.priority)
        if (cmp != 0) return cmp < 0
        return candidate.sequence < incumbent.sequence
    }

    private fun isOlderOrMoreUrgent(candidate: Waiter<P>, incumbent: Waiter<P>): Boolean {
        if (candidate.enqueuedAtMs != incumbent.enqueuedAtMs) {
            return candidate.enqueuedAtMs < incumbent.enqueuedAtMs
        }
        return isHigherUrgency(candidate, incumbent)
    }

    private fun resumeAll(granted: List<GrantedWaiter<P>>) {
        for (i in granted.indices) {
            val item = granted[i]
            val listener = item.waiter.listener
            if (listener != null) {
                item.waiter.token?.detach(listener)
            }
            item.waiter.cont.resume(item.permit) { _, _, _ -> release(item.permit) }
        }
    }

    companion object {
        const val DEFAULT_STARVATION_AGING_WINDOW_MS: Long = 2_000L
        const val DEFAULT_MAX_CONSECUTIVE_HIGH_PRIORITY_GRANTS: Int = 6
    }
}
