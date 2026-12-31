package app.linkpoint.core.util

import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class CancellableRunCatchingTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `returns success for normal and null values`() {
        val intResult = runCatchingCancellable { 42 }
        assertTrue(intResult.isSuccess)
        assertEquals(42, intResult.getOrNull())

        val nullResult = runCatchingCancellable<String?> { null }
        assertTrue(nullResult.isSuccess)
        assertNull(nullResult.getOrNull())

        val receiverResult = "linkpoint".runCatchingCancellable { length }
        assertTrue(receiverResult.isSuccess)
        assertEquals(9, receiverResult.getOrNull())
    }

    @Test
    fun `returns failure for non-cancellation exceptions`() {
        val boom = IllegalStateException("network failure")
        val result = runCatchingCancellable<Int> { throw boom }
        assertTrue(result.isFailure)
        assertSame(boom, result.exceptionOrNull())

        val ioBoom = IOException("disk full")
        val receiverResult = "ctx".runCatchingCancellable<String, Int> { throw ioBoom }
        assertTrue(receiverResult.isFailure)
        assertSame(ioBoom, receiverResult.exceptionOrNull())
    }

    @Test
    fun `rethrows CancellationException and subclasses unchanged`() {
        val cancel = CancellationException("cancelled")
        try {
            val _ = runCatchingCancellable<Unit> { throw cancel }
            fail("Expected CancellationException to be rethrown")
        } catch (caught: CancellationException) {
            assertSame(cancel, caught)
        }

        class CustomCancellation(message: String) : CancellationException(message)

        val customCancel = CustomCancellation("custom cancel")
        try {
            val _ = "receiver".runCatchingCancellable<String, Unit> { throw customCancel }
            fail("Expected CustomCancellation to be rethrown")
        } catch (caught: CancellationException) {
            assertSame(customCancel, caught)
        }
    }

    @Test
    fun `propagates coroutine cancellation without triggering failure handler and runs finally`() = runTest {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var finallyRan = false
        var failureHandlerRan = false

        val job = launch {
            try {
                val result = runCatchingCancellable {
                    withContext(Dispatchers.Default) {
                        entered.complete(Unit)
                        gate.await()
                    }
                }
                result.onFailure {
                    failureHandlerRan = true
                }
            } finally {
                finallyRan = true
            }
        }

        entered.await()
        job.cancel()
        job.join()

        assertTrue("Expected finally block to run on cancellation", finallyRan)
        assertFalse("Expected onFailure not to run on cancellation", failureHandlerRan)
    }
}
