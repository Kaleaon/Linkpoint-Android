package app.linkpoint.viewer.world.shared

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Synchronous, bounded main-thread marshaling helper for renderer entry points that may be called
 * from background threads (such as MCP worker pools) while mutating or traversing unsynchronized
 * main-thread render state (`drawn`, face arrays, texture caches).
 */
internal object MainThreadMarshal {
    const val DEFAULT_TIMEOUT_MS: Long = 1_000L

    /**
     * Executes [block] on the thread owning [mainHandler]'s looper.
     *
     * If the caller is already on that thread, [block] runs inline with no posting overhead.
     * Otherwise, [block] is posted to [mainHandler] and awaited for at most [timeoutMs] ms.
     */
    fun <T> runOnMainThreadBounded(
        mainHandler: Handler,
        operationName: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        block: () -> T,
    ): T {
        val targetLooper = mainHandler.looper
        return runOnLooperBounded(
            isOnTargetThread = { Looper.myLooper() == targetLooper },
            postToTarget = { runnable -> mainHandler.post(runnable) },
            operationName = operationName,
            timeoutMs = timeoutMs,
            block = block,
        )
    }

    internal fun <T> runOnLooperBounded(
        isOnTargetThread: () -> Boolean,
        postToTarget: (Runnable) -> Boolean,
        operationName: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        block: () -> T,
    ): T {
        if (isOnTargetThread()) {
            return block()
        }
        val latch = CountDownLatch(1)
        val outcomeRef = AtomicReference<Result<T>?>()
        val cancelled = AtomicBoolean(false)
        val posted = postToTarget(
            Runnable {
                if (cancelled.get()) {
                    return@Runnable
                }
                val outcome = try {
                    Result.success(block())
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                outcomeRef.set(outcome)
                latch.countDown()
            },
        )
        if (!posted) {
            throw IllegalStateException("Main looper unavailable while posting $operationName")
        }
        val completed = try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (ie: InterruptedException) {
            cancelled.set(true)
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while awaiting main thread for $operationName", ie)
        }
        if (!completed) {
            cancelled.set(true)
            throw TimeoutException("Timed out after ${timeoutMs}ms waiting for main thread during $operationName")
        }
        val outcome = outcomeRef.get()
            ?: throw IllegalStateException("Main thread completed $operationName without producing a result")
        return outcome.getOrThrow()
    }
}
