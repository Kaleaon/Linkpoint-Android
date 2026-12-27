package app.linkpoint.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PriorityConcurrencyGateTest {
    @Test
    fun wakesWaitersInStrictPriorityOrderWithFifoTieBreaking() = runBlocking {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CountDownLatch(1)
        val releaseHolder = CompletableDeferred<Unit>()
        val wakeOrder = CopyOnWriteArrayList<String>()

        val holder = launch(Dispatchers.Default) {
            gate.withPermit(priority = 10) {
                holderStarted.countDown()
                releaseHolder.await()
            }
        }
        assertTrue(holderStarted.await(5, TimeUnit.SECONDS))

        val jobs = listOf(
            "low-1" to 30,
            "mid-1" to 20,
            "high-1" to 10,
            "mid-2" to 20,
            "high-2" to 10,
        ).map { (label, prio) ->
            launch(Dispatchers.Default) {
                gate.withPermit(priority = prio) {
                    wakeOrder += label
                }
            }.also {
                // Ensure deterministic enqueue order for FIFO tie-breaking assertions.
                val expectedWaiters = wakeOrder.size + 1
                withTimeout(5_000) {
                    while (gate.waitingCount < expectedWaiters && !it.isCompleted) {
                        delay(1)
                    }
                }
            }
        }

        // Wait until all 5 waiters are registered in the gate.
        withTimeout(5_000) {
            while (gate.waitingCount < 5) {
                delay(1)
            }
        }

        releaseHolder.complete(Unit)
        holder.join()
        jobs.forEach { it.join() }

        assertEquals(listOf("high-1", "high-2", "mid-1", "mid-2", "low-1"), wakeOrder)
        assertEquals(0, gate.activePermits)
        assertEquals(0, gate.waitingCount)
    }

    @Test
    fun dynamicReprioritizationPromotesQueuedTokenAheadOfOthers() = runBlocking {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CountDownLatch(1)
        val releaseHolder = CompletableDeferred<Unit>()
        val wakeOrder = CopyOnWriteArrayList<String>()

        val holder = launch(Dispatchers.Default) {
            gate.withPermit(priority = 0) {
                holderStarted.countDown()
                releaseHolder.await()
            }
        }
        assertTrue(holderStarted.await(5, TimeUnit.SECONDS))

        val midToken = PriorityToken(20)
        val promotedToken = PriorityToken(100)

        val midJob = launch(Dispatchers.Default) {
            gate.withPermit(midToken) {
                wakeOrder += "mid"
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 1) delay(1)
        }

        val promotedJob = launch(Dispatchers.Default) {
            gate.withPermit(promotedToken) {
                wakeOrder += "promoted"
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 2) delay(1)
        }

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
    fun promotingNormalTokenToHighPriorityClaimsFreeReservedPermit() = runBlocking {
        val gate = PriorityConcurrencyGate<Int>(
            initialLimit = 1,
            initialReservedHighPriorityPermits = 1,
            isHighPriority = { it <= 10 },
        )
        val holderStarted = CountDownLatch(1)
        val releaseHolder = CompletableDeferred<Unit>()
        val promotedEntered = CountDownLatch(1)

        // Normal holder consumes the single normal permit; reserved high-priority permit is still free.
        val holder = launch(Dispatchers.Default) {
            gate.withPermit(priority = 50) {
                holderStarted.countDown()
                releaseHolder.await()
            }
        }
        assertTrue(holderStarted.await(5, TimeUnit.SECONDS))

        val token = PriorityToken(80)
        val waiter = launch(Dispatchers.Default) {
            gate.withPermit(token) {
                promotedEntered.countDown()
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 1) delay(1)
        }

        // Promote waiter to high priority -> must immediately claim the reserved permit!
        assertTrue(token.promote(5))
        assertTrue("Promoted waiter must wake immediately on reserved permit", promotedEntered.await(5, TimeUnit.SECONDS))

        releaseHolder.complete(Unit)
        holder.join()
        waiter.join()
        assertEquals(0, gate.activePermits)
    }

    @Test
    fun updateLimitLowersAndRaisesCeilingWithoutCancellingActiveHolders() = runBlocking {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 3)
        val enteredInitial = CountDownLatch(3)
        val releaseInitial = CompletableDeferred<Unit>()
        val active = AtomicInteger(0)
        val peakAfterDowngrade = AtomicInteger(0)

        val initial = List(3) {
            launch(Dispatchers.Default) {
                gate.withPermit(priority = 10) {
                    active.incrementAndGet()
                    enteredInitial.countDown()
                    releaseInitial.await()
                    active.decrementAndGet()
                }
            }
        }
        assertTrue(enteredInitial.await(5, TimeUnit.SECONDS))

        // Lower ceiling from 3 to 1 while 3 holders are active.
        gate.updateLimit(1)
        assertEquals(1, gate.maxPermits)
        assertEquals(3, gate.activePermits)

        // Release active holders: all must complete cleanly.
        releaseInitial.complete(Unit)
        initial.forEach { it.join() }
        assertEquals(0, gate.activePermits)

        // Queue 3 waiters under limit 1, then raise ceiling to 3 and verify all wake.
        val enteredOne = CountDownLatch(1)
        val enteredAll = CountDownLatch(3)
        val releaseWave = CompletableDeferred<Unit>()
        val wave = List(3) { idx ->
            launch(Dispatchers.Default) {
                gate.withPermit(priority = idx) {
                    val now = active.incrementAndGet()
                    peakAfterDowngrade.accumulateAndGet(now, ::maxOf)
                    enteredOne.countDown()
                    enteredAll.countDown()
                    releaseWave.await()
                    active.decrementAndGet()
                }
            }
        }
        assertTrue(enteredOne.await(5, TimeUnit.SECONDS))
        withTimeout(5_000) {
            while (gate.waitingCount < 2) delay(1)
        }
        assertEquals(1, peakAfterDowngrade.get())

        gate.updateLimit(3)
        assertTrue("Raising limit must wake queued waiters", enteredAll.await(5, TimeUnit.SECONDS))
        releaseWave.complete(Unit)
        wave.forEach { it.join() }
        assertEquals(0, gate.activePermits)
    }

    @Test
    fun cancellationRemovesQueuedWaiterAndNeverLeaksPermits() = runBlocking {
        val gate = PriorityConcurrencyGate<Int>(initialLimit = 1)
        val holderStarted = CountDownLatch(1)
        val releaseHolder = CompletableDeferred<Unit>()

        val holder = launch(Dispatchers.Default) {
            gate.withPermit(priority = 1) {
                holderStarted.countDown()
                releaseHolder.await()
            }
        }
        assertTrue(holderStarted.await(5, TimeUnit.SECONDS))

        val cancelledJob = async(Dispatchers.Default) {
            gate.withPermit(priority = 2) {
                "should-not-run"
            }
        }
        val liveJob = async(Dispatchers.Default) {
            gate.withPermit(priority = 3) {
                "live-ok"
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 2) delay(1)
        }

        cancelledJob.cancel(CancellationException("user culled"))
        withTimeout(5_000) {
            while (gate.waitingCount > 1) delay(1)
        }
        assertEquals(1, gate.waitingCount)

        releaseHolder.complete(Unit)
        holder.join()
        assertEquals("live-ok", withTimeout(5_000) { liveJob.await() })
        assertEquals(0, gate.activePermits)
        assertEquals(0, gate.waitingCount)
    }

    @Test
    fun starvationPreventionWakesLowPriorityWaiterUnderContinuousHighPriorityLoad() = runBlocking {
        val nowMs = AtomicLong(1_000L)
        val gate = PriorityConcurrencyGate<Int>(
            initialLimit = 1,
            initialReservedHighPriorityPermits = 1,
            isHighPriority = { it <= 10 },
            clockMs = nowMs::get,
            starvationAgingWindowMs = 5_000L,
            maxConsecutiveHighPriorityGrants = 3,
        )

        val highHoldersStarted = CountDownLatch(2)
        val releaseHolders = CompletableDeferred<Unit>()
        val holders = List(2) {
            launch(Dispatchers.Default) {
                gate.withPermit(priority = 1) {
                    highHoldersStarted.countDown()
                    releaseHolders.await()
                }
            }
        }
        assertTrue(highHoldersStarted.await(5, TimeUnit.SECONDS))

        val wakeOrder = CopyOnWriteArrayList<String>()
        val lowJob = launch(Dispatchers.Default) {
            gate.withPermit(priority = 100) {
                wakeOrder += "low"
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 1) delay(1)
        }

        val highJobs = List(6) { idx ->
            launch(Dispatchers.Default) {
                gate.withPermit(priority = 1) {
                    wakeOrder += "high-$idx"
                }
            }
        }
        withTimeout(5_000) {
            while (gate.waitingCount < 7) delay(1)
        }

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
