package app.linkpoint.core.image

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.DynamicConcurrencyGate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class TextureHttpMissTrackerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun cancelledWaiterIsNotAMissAndActualRetriesCountOnce() = runBlocking {
        val gate = DynamicConcurrencyGate(1)
        var misses = 0
        var requests = 0
        val tracker = TextureHttpMissTracker { misses += 1 }
        gate.acquire()
        try {
            val queued = async(start = CoroutineStart.UNDISPATCHED) {
                tracker.withPermit(gate) { requests += 1 }
            }
            assertFalse(queued.isCompleted)
            queued.cancelAndJoin()
            assertEquals(0, misses)
            assertEquals(0, requests)
        } finally {
            gate.release()
        }
        repeat(2) {
            tracker.withPermit(gate) { requests += 1 }
        }
        assertEquals(1, misses)
        assertEquals(2, requests)
        assertEquals(0, gate.activePermits)
    }
}
