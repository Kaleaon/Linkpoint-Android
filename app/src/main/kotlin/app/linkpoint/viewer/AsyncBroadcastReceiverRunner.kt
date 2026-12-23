package app.linkpoint.viewer

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Shared coroutine lifecycle harness for [android.content.BroadcastReceiver] implementations
 * that offload `goAsync()` work off the Main thread.
 *
 * Each receiver class should own its own [AsyncBroadcastReceiverRunner] instance so
 * [awaitPendingWorkForTesting] remains isolated per receiver during tests.
 */
internal class AsyncBroadcastReceiverRunner {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ ->
        // Contain uncaught dispatcher/launch failures on scope so they never crash the process.
    }
    private val scope = CoroutineScope(SupervisorJob() + exceptionHandler)
    private val activeJobs = CopyOnWriteArrayList<Job>()

    /**
     * Runs [work] on [dispatcher] bounded by [timeoutMs], ensuring [finishPendingResult] is
     * invoked at most once even on exceptions, timeouts, or synchronous dispatcher rejection.
     */
    fun launchBounded(
        dispatcher: CoroutineDispatcher,
        timeoutMs: Long,
        finishPendingResult: (() -> Unit)?,
        work: suspend () -> Unit,
    ) {
        launchManaged(
            dispatcher = dispatcher,
            finishPendingResult = finishPendingResult,
        ) {
            withTimeout(timeoutMs) {
                work()
            }
        }
    }

    /**
     * Runs [block] on [dispatcher] with lazy job registration, single-call [AtomicBoolean]
     * finish guarding, exception containment, and outer-catch job cleanup.
     */
    fun launchManaged(
        dispatcher: CoroutineDispatcher,
        finishPendingResult: (() -> Unit)?,
        onUnhandledError: () -> Unit = {},
        block: suspend () -> Unit,
    ) {
        val finished = AtomicBoolean(false)
        fun finishOnce() {
            if (finished.compareAndSet(false, true)) {
                finishPendingResult?.invoke()
            }
        }

        var receiverJob: Job? = null
        try {
            // LAZY so the job is registered in activeJobs (and its removal
            // handler installed) before it can run: launching first left a
            // window where awaitPendingWorkForTesting could observe an
            // empty list while work was already in flight, and where a
            // fast completion raced registration.
            val job = scope.launch(dispatcher, CoroutineStart.LAZY) {
                try {
                    block()
                } catch (_: Throwable) {
                    // Prevent uncaught exceptions or timeouts from crashing the process;
                    // finishOnce() still runs in finally below.
                    try {
                        onUnhandledError()
                    } catch (_: Throwable) {
                        // Ignore secondary failure while handling error callback.
                    }
                } finally {
                    finishOnce()
                }
            }
            receiverJob = job
            val _ = activeJobs.add(job)
            val _ = job.invokeOnCompletion {
                val _ = activeJobs.remove(job)
            }
            val _ = job.start()
        } catch (_: Throwable) {
            receiverJob?.let {
                val _ = activeJobs.remove(it)
                it.cancel()
            }
            try {
                onUnhandledError()
            } catch (_: Throwable) {
                // Ignore secondary failure while handling launch error.
            } finally {
                finishOnce()
            }
        }
    }

    /**
     * Launches an untracked coroutine on this runner's [SupervisorJob] scope so long-running
     * work (such as approval waits) can outlive a bounded broadcast wait without being cancelled.
     */
    fun launchDetached(
        dispatcher: CoroutineDispatcher,
        block: suspend () -> Unit,
    ): Job = scope.launch(dispatcher) {
        block()
    }

    suspend fun awaitPendingWorkForTesting() {
        while (true) {
            // Snapshot through the CopyOnWriteArrayList iterator, which
            // traverses the array as of iterator creation. Kotlin's
            // Collection.toList() instead sizes the list and then reads
            // elementAt(0) for the single-element case, so a job
            // completing (and removing itself) between the size check
            // and the read throws ArrayIndexOutOfBoundsException.
            val snapshot = buildList { for (job in activeJobs) add(job) }
            if (snapshot.isEmpty()) return
            for (job in snapshot) {
                job.join()
            }
        }
    }

    companion object {
        internal const val DEFAULT_TIMEOUT_MS: Long = 8_000L
    }
}
