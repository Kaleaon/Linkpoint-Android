package app.linkpoint.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class PriorityConcurrencyGateTest {
    @Test
    fun wakesWaitersInStrictPriorityOrderWithFifoTieBreaking() = runTest {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val wakeOrder = mutableListOf<String>()

        val holder = launch {
            gate.withPermit(priority = 10) {
                holderStarted.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        assertTrue(holderStarted.isCompleted)
        assertEquals(1, gate.activePermits)

        val jobs = listOf(
            "low-1" to 30,
            "mid-1" to 20,
            "high-1" to 10,
            "mid-2" to 20,
            "high-2" to 10,
        ).mapIndexed { index, (label, prio) ->
            val job = launch {
                gate.withPermit(priority = prio) {
                    wakeOrder += label
                }
            }
            // Ensure deterministic enqueue order for FIFO tie-breaking assertions.
            runCurrent()
            assertEquals(index + 1, gate.waitingCount)
            job
        }
        assertEquals(5, gate.waitingCount)

        releaseHolder.complete(Unit)
        holder.join()
        jobs.forEach { it.join() }

        assertEquals(listOf("high-1", "high-2", "mid-1", "mid-2", "low-1"), wakeOrder)
        assertEquals(0, gate.activePermits)
        assertEquals(0, gate.waitingCount)
    }

    @Test
    fun dynamicReprioritizationPromotesQueuedTokenAheadOfOthers() = runTest {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val wakeOrder = mutableListOf<String>()

        val holder = launch {
            gate.withPermit(priority = 0) {
                holderStarted.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        assertTrue(holderStarted.isCompleted)
        assertEquals(1, gate.activePermits)

        val midToken = PriorityToken(20)
        val promotedToken = PriorityToken(100)

        val midJob = launch {
            gate.withPermit(midToken) {
                wakeOrder += "mid"
            }
        }
        runCurrent()
        assertEquals(1, gate.waitingCount)

        val promotedJob = launch {
            gate.withPermit(promotedToken) {
                wakeOrder += "promoted"
            }
        }
        runCurrent()
        assertEquals(2, gate.waitingCount)

        // Promote the low-priority token above mid while both are waiting.
        assertTrue(promotedToken.promote(5))

        releaseHolder.complete(Unit)
        holder.join()
        midJob.join()
        promotedJob.join()

        assertEquals(listOf("promoted", "mid"), wakeOrder)
        assertEquals(0, gate.activePermits)
    }

    @Test
    fun promotingNormalTokenToHighPriorityClaimsFreeReservedPermit() = runTest {
        val gate = PriorityConcurrencyGate<Int>(
            initialLimit = 1,
            initialReservedHighPriorityPermits = 1,
            isHighPriority = { it <= 10 },
        )
        val holderStarted = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()
        val promotedEntered = CompletableDeferred<Unit>()

        // Normal holder consumes the single normal permit; reserved high-priority permit is still free.
        val holder = launch {
            gate.withPermit(priority = 50) {
                holderStarted.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        assertTrue(holderStarted.isCompleted)
        assertEquals(1, gate.activePermits)

        val token = PriorityToken(80)
        val waiter = launch {
            gate.withPermit(token) {
                promotedEntered.complete(Unit)
            }
        }
        runCurrent()
        assertEquals(1, gate.waitingCount)

        // Promote waiter to high priority -> must immediately claim the reserved permit!
        assertTrue(token.promote(5))
        runCurrent()
        assertTrue("Promoted waiter must wake immediately on reserved permit", promotedEntered.isCompleted)

        releaseHolder.complete(Unit)
        holder.join()
        waiter.join()
        assertEquals(0, gate.activePermits)
    }

    @Test
    fun updateLimitLowersAndRaisesCeilingWithoutCancellingActiveHolders() = runTest {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 3)
        var enteredInitial = 0
        val releaseInitial = CompletableDeferred<Unit>()
        var active = 0
        var peakAfterDowngrade = 0

        val initial = List(3) {
            launch {
                gate.withPermit(priority = 10) {
                    active++
                    enteredInitial++
                    releaseInitial.await()
                    active--
                }
            }
        }
        runCurrent()
        assertEquals(3, enteredInitial)
        assertEquals(3, gate.activePermits)

        // Lower ceiling from 3 to 1 while 3 holders are active.
        gate.updateLimit(1)
        assertEquals(1, gate.maxPermits)
        assertEquals(3, gate.activePermits)

        // Release active holders: all must complete cleanly.
        releaseInitial.complete(Unit)
        initial.forEach { it.join() }
        assertEquals(0, gate.activePermits)

        // Queue 3 waiters under limit 1, then raise ceiling to 3 and verify all wake.
        var enteredWave = 0
        val releaseWave = CompletableDeferred<Unit>()
        val wave = List(3) { idx ->
            launch {
                gate.withPermit(priority = idx) {
                    val now = ++active
                    peakAfterDowngrade = maxOf(peakAfterDowngrade, now)
                    enteredWave++
                    releaseWave.await()
                    active--
                }
            }
        }
        runCurrent()
        assertEquals(1, enteredWave)
        assertEquals(2, gate.waitingCount)
        assertEquals(1, peakAfterDowngrade)

        gate.updateLimit(3)
        runCurrent()
        assertEquals("Raising limit must wake queued waiters", 3, enteredWave)
        assertEquals(3, gate.activePermits)
        assertEquals(0, gate.waitingCount)
        releaseWave.complete(Unit)
        wave.forEach { it.join() }
        assertEquals(0, gate.activePermits)
    }

    @Test
    fun cancellationRemovesQueuedWaiterAndNeverLeaksPermits() = runTest {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CompletableDeferred<Unit>()
        val releaseHolder = CompletableDeferred<Unit>()

        val holder = launch {
            gate.withPermit(priority = 1) {
                holderStarted.complete(Unit)
                releaseHolder.await()
            }
        }
        runCurrent()
        assertTrue(holderStarted.isCompleted)
        assertEquals(1, gate.activePermits)

        val cancelledJob = async {
            gate.withPermit(priority = 2) {
                "should-not-run"
            }
        }
        val liveJob = async {
            gate.withPermit(priority = 3) {
                "live-ok"
            }
        }
        runCurrent()
        assertEquals(2, gate.waitingCount)

        cancelledJob.cancel(CancellationException("user culled"))
        runCurrent()
        assertEquals(1, gate.waitingCount)

        releaseHolder.complete(Unit)
        holder.join()
        assertEquals("live-ok", liveJob.await())
        assertEquals(0, gate.activePermits)
        assertEquals(0, gate.waitingCount)
    }

    @Test
    fun starvationPreventionWakesLowPriorityWaiterUnderContinuousHighPriorityLoad() = runTest {
        val nowMs = AtomicLong(1_000L)
        val gate = PriorityConcurrencyGate<Int>(
            initialLimit = 1,
            initialReservedHighPriorityPermits = 1,
            isHighPriority = { it <= 10 },
            clockMs = nowMs::get,
            starvationAgingWindowMs = 5_000L,
            maxConsecutiveHighPriorityGrants = 3,
        )

        var highHoldersStarted = 0
        val releaseHolders = CompletableDeferred<Unit>()
        val holders = List(2) {
            launch {
                gate.withPermit(priority = 1) {
                    highHoldersStarted++
                    releaseHolders.await()
                }
            }
        }
        runCurrent()
        assertEquals(2, highHoldersStarted)
        assertEquals(2, gate.activePermits)

        val wakeOrder = mutableListOf<String>()
        val lowJob = launch {
            gate.withPermit(priority = 100) {
                wakeOrder += "low"
            }
        }
        runCurrent()
        assertEquals(1, gate.waitingCount)

        val highJobs = List(6) { idx ->
            launch {
                gate.withPermit(priority = 1) {
                    wakeOrder += "high-$idx"
                }
            }
        }
        runCurrent()
        assertEquals(7, gate.waitingCount)

        releaseHolders.complete(Unit)
        holders.forEach { it.join() }
        lowJob.join()
        highJobs.forEach { it.join() }

        val lowIndex = wakeOrder.indexOf("low")
        assertTrue(
            "Low-priority waiter must be granted before all 6 high-priority waiters finish (order=$wakeOrder)",
            lowIndex in 0..4,
        )
        assertEquals(0, gate.activePermits)
    }
}
