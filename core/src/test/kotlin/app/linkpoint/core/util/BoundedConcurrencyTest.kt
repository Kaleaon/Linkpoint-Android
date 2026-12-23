package app.linkpoint.core.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BoundedConcurrencyTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `mapBoundedParallel caps concurrency and preserves input order`() = runTest {
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val inputs = (1..10).toList()

        val startTime = testScheduler.currentTime
        val results = mapBoundedParallel(inputs, maxConcurrency = 4) { index, value ->
            val current = inFlight.incrementAndGet()
            maxInFlight.accumulateAndGet(current, ::maxOf)
            try {
                // Reverse delays so later items complete earlier, verifying output order is preserved.
                delay(100L)
                index to (value * 10)
            } finally {
                inFlight.decrementAndGet()
            }
        }
        val elapsed = testScheduler.currentTime - startTime

        assertEquals(inputs.mapIndexed { idx, v -> idx to (v * 10) }, results)
        assertEquals(4, maxInFlight.get())
        // 10 items at concurrency 4 -> ceil(10 / 4) = 3 waves of 100ms = 300ms (vs 1000ms sequential).
        assertEquals(300L, elapsed)
    }

    @Test
    fun `mapBoundedParallel cancels sibling tasks on failure`() = runTest {
        val started = AtomicInteger(0)
        val cancelled = AtomicInteger(0)

        var thrown: Throwable? = null
        try {
            val _ = mapBoundedParallel((1..8).toList(), maxConcurrency = 4) { _, item ->
                started.incrementAndGet()
                try {
                    if (item == 2) {
                        delay(20L)
                        throw IllegalStateException("boom")
                    }
                    delay(500L)
                    item
                } catch (e: CancellationException) {
                    cancelled.incrementAndGet()
                    throw e
                }
            }
        } catch (e: IllegalStateException) {
            thrown = e
        }

        assertEquals("boom", thrown?.message)
        assertTrue("Expected sibling tasks to be cancelled", cancelled.get() >= 1)
        assertTrue("Expected queued tasks beyond permit limit not to all start", started.get() <= 4)
    }
}
