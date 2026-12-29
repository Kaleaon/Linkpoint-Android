package app.linkpoint.viewer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class AsyncBroadcastReceiverRunnerTest {

    @Test
    fun launchBoundedExecutesWorkAndCallsFinishOnce() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val workRan = AtomicBoolean(false)
        val finishCalls = AtomicInteger(0)

        runner.launchBounded(
            dispatcher = dispatcher,
            timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
        ) {
            workRan.set(true)
        }

        assertFalse("Work must not run synchronously before dispatcher advances", workRan.get())
        assertEquals(0, finishCalls.get())

        advanceUntilIdle()
        runner.awaitPendingWorkForTesting()

        assertTrue(workRan.get())
        assertEquals(1, finishCalls.get())
    }

    @Test
    fun launchBoundedCancelsWorkOnTimeoutAndCallsFinishOnce() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val started = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val finishCalls = AtomicInteger(0)

        runner.launchBounded(
            dispatcher = dispatcher,
            timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
        ) {
            started.set(true)
            try {
                gate.await()
            } catch (e: CancellationException) {
                cancelled.set(true)
                throw e
            }
        }

        advanceTimeBy(AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS - 1L)
        assertTrue(started.get())
        assertFalse(cancelled.get())
        assertEquals(0, finishCalls.get())

        advanceTimeBy(1L)
        runner.awaitPendingWorkForTesting()

        assertTrue("Bounded work must be cancelled on timeout", cancelled.get())
        assertEquals(1, finishCalls.get())
    }

    @Test
    fun launchBoundedContainsExceptionsAndCallsFinishOnce() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val finishCalls = AtomicInteger(0)

        runner.launchBounded(
            dispatcher = dispatcher,
            timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
        ) {
            throw IllegalStateException("Simulated broadcast failure")
        }

        advanceUntilIdle()
        runner.awaitPendingWorkForTesting()

        assertEquals(1, finishCalls.get())
    }

    @Test
    fun launchBoundedCleansUpJobAndCallsFinishOnceOnSynchronousDispatcherRejection() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val finishCalls = AtomicInteger(0)
        val workRan = AtomicBoolean(false)
        val rejectingDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable): Unit = throw RejectedExecutionException("Simulated dispatcher rejection")
        }

        runner.launchBounded(
            dispatcher = rejectingDispatcher,
            timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
        ) {
            workRan.set(true)
        }

        runner.awaitPendingWorkForTesting()

        assertFalse(workRan.get())
        assertEquals(1, finishCalls.get())
    }

    @Test
    fun launchManagedCallsFinishAtMostOnceWhenBothInnerCleanupAndOuterRejectionOccur() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val finishCalls = AtomicInteger(0)
        val errorCallbackCalls = AtomicInteger(0)
        val runThenThrowDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                block.run()
                throw RejectedExecutionException("Simulated post-run dispatch rejection")
            }
        }

        runner.launchManaged(
            dispatcher = runThenThrowDispatcher,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
            onUnhandledError = {
                val _ = errorCallbackCalls.incrementAndGet()
            },
        ) {
            // Completes synchronously inside dispatch(), triggering coroutine finally { finishOnce() },
            // after which dispatch() throws into the outer catch { ... finally { finishOnce() } }.
        }

        runner.awaitPendingWorkForTesting()

        assertEquals("finish() must run at most once", 1, finishCalls.get())
        assertEquals(1, errorCallbackCalls.get())
    }

    @Test
    fun launchManagedInvokesOnUnhandledErrorAndStillFinishesWhenErrorCallbackThrows() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val finishCalls = AtomicInteger(0)
        val errorCallbackCalls = AtomicInteger(0)

        runner.launchManaged(
            dispatcher = dispatcher,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
            onUnhandledError = {
                val _ = errorCallbackCalls.incrementAndGet()
                throw IllegalStateException("Secondary callback failure")
            },
        ) {
            throw IllegalStateException("Primary work failure")
        }

        advanceUntilIdle()
        runner.awaitPendingWorkForTesting()

        assertEquals(1, errorCallbackCalls.get())
        assertEquals(1, finishCalls.get())
    }

    @Test
    fun launchDetachedSurvivesManagedTimeoutAndContainsUncaughtExceptions() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate = CompletableDeferred<Unit>()
        val detachedCancelled = AtomicBoolean(false)
        val detachedCompleted = CompletableDeferred<Unit>()
        val timedOut = AtomicBoolean(false)
        val finishCalls = AtomicInteger(0)

        runner.launchManaged(
            dispatcher = dispatcher,
            finishPendingResult = {
                val _ = finishCalls.incrementAndGet()
            },
        ) {
            val workDeferred = CompletableDeferred<Unit>()
            val _ = runner.launchDetached(dispatcher) {
                try {
                    gate.await()
                    val _ = workDeferred.complete(Unit)
                    throw IllegalStateException("Late detached failure")
                } catch (e: CancellationException) {
                    detachedCancelled.set(true)
                    throw e
                } finally {
                    val _ = detachedCompleted.complete(Unit)
                }
            }
            val result = withTimeoutOrNull(AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS) {
                workDeferred.await()
            }
            timedOut.set(result == null)
        }

        advanceTimeBy(AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS)
        runner.awaitPendingWorkForTesting()

        assertTrue(timedOut.get())
        assertEquals(1, finishCalls.get())
        assertFalse("Detached work must not be cancelled when managed wait times out", detachedCancelled.get())
        assertFalse(detachedCompleted.isCompleted)

        val _ = gate.complete(Unit)
        advanceUntilIdle()
        detachedCompleted.await()

        assertFalse(detachedCancelled.get())
        assertEquals(1, finishCalls.get())
    }

    @Test
    fun awaitPendingWorkForTestingConvergesAcrossConcurrentAndChainedJobs() = runTest {
        val runner = AsyncBroadcastReceiverRunner()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val chainedDone = AtomicBoolean(false)
        val finishCalls = AtomicInteger(0)

        runner.launchBounded(
            dispatcher = dispatcher,
            timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
            finishPendingResult = { val _ = finishCalls.incrementAndGet() },
        ) {
            gate1.await()
            runner.launchBounded(
                dispatcher = dispatcher,
                timeoutMs = AsyncBroadcastReceiverRunner.DEFAULT_TIMEOUT_MS,
                finishPendingResult = { val _ = finishCalls.incrementAndGet() },
            ) {
                gate2.await()
                chainedDone.set(true)
            }
        }

        val awaitDone = AtomicBoolean(false)
        val waiter = launch(dispatcher) {
            runner.awaitPendingWorkForTesting()
            awaitDone.set(true)
        }

        runCurrent()
        assertFalse("awaitPendingWorkForTesting must wait while job 1 is active", awaitDone.get())

        val _ = gate1.complete(Unit)
        runCurrent()
        assertFalse("awaitPendingWorkForTesting must also wait for chained job 2", awaitDone.get())

        val _ = gate2.complete(Unit)
        runCurrent()
        waiter.join()

        assertTrue(chainedDone.get())
        assertTrue(awaitDone.get())
        assertEquals(2, finishCalls.get())
    }
}
